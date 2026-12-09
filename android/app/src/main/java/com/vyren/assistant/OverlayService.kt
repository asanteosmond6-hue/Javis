package com.vyren.assistant

import android.Manifest
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telephony.SmsManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.random.Random

/**
 * VYREN's movable hovering robot companion. A foreground microphone service
 * listens for the user's configurable wake nickname and then accepts a command.
 */
class OverlayService : Service() {
    companion object {
        @Volatile var instance: OverlayService? = null
        @Volatile var appVisible = false
        const val ACTION_STOP = "com.vyren.assistant.STOP_FLOATING"
        const val ACTION_MUTE = "com.vyren.assistant.TOGGLE_QUIET"
        private const val CHANNEL = "vyren_floating"
        private const val NOTIF_ID = 77

        fun notifyAppVisible(visible: Boolean) {
            appVisible = visible
            instance?.applyVisibility()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var orb: OrbView? = null
    private lateinit var lp: WindowManager.LayoutParams
    private var roamAnim: ValueAnimator? = null
    private var roamSequence = 0
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var speaking = false
    private var muted = false
    private var wakeWord = "vyren"
    private var wakeModeEnabled = true
    private var wakeMonitoring = false
    private var commandCapture = false
    private var wakeTriggered = false
    private var resumeWakeAfterSpeech = false
    private var wakeRetryMs = 900L
    private var recognitionGeneration = 0

    private val roamTask = object : Runnable {
        override fun run() {
            roam()
            handler.postDelayed(this, Random.nextLong(20000, 45000))
        }
    }
    private val pesterTask = object : Runnable {
        override fun run() {
            pester()
            handler.postDelayed(this, Random.nextLong(2 * 60000L, 5 * 60000L))
        }
    }
    private val history = ArrayList<Pair<String, String>>()
    private var pending: (() -> Unit)? = null
    private var listenAfterSpeech = false
    private var lastInteraction = SystemClock.elapsedRealtime()
    private var busyAi = false
    @Volatile private var serviceDestroyed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        try {
            val n = buildNotification()
            val micGranted = ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (Build.VERSION.SDK_INT >= 34) {
                val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    (if (micGranted) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
                startForeground(NOTIF_ID, n, types)
            } else if (Build.VERSION.SDK_INT >= 30 && micGranted) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else startForeground(NOTIF_ID, n)
        } catch (e: Exception) { stopSelf(); return }

        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        addOrb()
        wakeWord = getSharedPreferences("vyren_voice", MODE_PRIVATE).getString("wake_word", "vyren") ?: "vyren"
        initSpeech()
        handler.postDelayed(roamTask, 15000)
        handler.postDelayed(pesterTask, Random.nextLong(90 * 1000L, 3 * 60000L))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_MUTE -> { muted = !muted; refreshNotification() }
        }
        intent?.getStringExtra("wake_word")?.let { setWakeWord(it) }
        return START_STICKY
    }

    override fun onDestroy() {
        serviceDestroyed = true
        instance = null
        handler.removeCallbacksAndMessages(null)
        roamAnim?.cancel()
        try { recognizer?.destroy() } catch (_: Exception) {}
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
        try { orb?.let { wm.removeView(it) } } catch (_: Exception) {}
        orb = null
        super.onDestroy()
    }

    internal fun setWakeWord(value: String) {
        val clean = value.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ").take(32)
        if (clean.isBlank()) return
        wakeWord = clean
        getSharedPreferences("vyren_voice", MODE_PRIVATE).edit().putString("wake_word", clean).apply()
        refreshNotification()
        if (wakeModeEnabled && !speaking) {
            stopRecognizer()
            handler.postDelayed({ startWakeListening() }, 250)
        }
    }

    // ---------- orb window ----------
    private fun addOrb() {
        val dm = resources.displayMetrics
        val size = (128 * dm.density).toInt()
        lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dm.widthPixels - size - (16 * dm.density).toInt()
            y = dm.heightPixels / 2
        }
        val view = OrbView(this)
        val slop = 12 * dm.density
        view.setOnTouchListener(object : View.OnTouchListener {
            var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
            var downTime = 0L; var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y
                        downTime = e.eventTime; moved = false
                        roamSequence++
                        roamAnim?.cancel()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val mx = e.rawX - downX
                        val my = e.rawY - downY
                        if (!moved && (abs(mx) > slop || abs(my) > slop)) moved = true
                        if (moved) { lp.x = (startX + mx).toInt(); lp.y = (startY + my).toInt(); updateOrb() }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            if (e.eventTime - downTime > 700) openVyren() else onTap()
                        }
                    }
                }
                return true
            }
        })
        orb = view
        try { wm.addView(view, lp) } catch (e: Exception) { stopSelf(); return }
        applyVisibility()
    }

    internal fun applyVisibility() {
        orb?.visibility = if (appVisible) View.GONE else View.VISIBLE
    }

    private fun updateOrb() {
        try { orb?.let { wm.updateViewLayout(it, lp) } } catch (_: Exception) {}
    }

    /** Fast, playful screen-crossing routine: left edge, upward dash, downward dash,
     * a short laugh animation, then a settle into the upper-right corner. */
    private fun roam() {
        val view = orb ?: return
        if (appVisible || listening || speaking) return
        val dm = resources.displayMetrics
        val size = lp.width
        val minX = (dm.widthPixels * 0.025f).toInt()
        val maxX = dm.widthPixels - size - minX
        val minY = (dm.heightPixels * 0.08f).toInt()
        val maxY = dm.heightPixels - size - (dm.heightPixels * 0.10f).toInt()
        if (maxX <= minX || maxY <= minY) return

        val token = ++roamSequence
        roamAnim?.cancel()
        val startX = lp.x.coerceIn(minX, maxX)
        val startY = lp.y.coerceIn(minY, maxY)
        // Three rapid dashes: touch the left edge, sweep right while rising,
        // then sweep left while dropping. The endpoint touches the edge again.
        val xs = intArrayOf(startX, minX, maxX, minX)
        val ys = intArrayOf(startY, startY, minY, maxY)
        var lastSegment = 0
        roamAnim = ValueAnimator.ofFloat(0f, 3f).apply {
            duration = 3000L
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { animation ->
                if (token != roamSequence) return@addUpdateListener
                val value = animation.animatedValue as Float
                val segment = value.toInt().coerceIn(0, 2)
                val fraction = (value - segment).coerceIn(0f, 1f)
                lp.x = (xs[segment] + (xs[segment + 1] - xs[segment]) * fraction).toInt()
                lp.y = (ys[segment] + (ys[segment + 1] - ys[segment]) * fraction).toInt()
                updateOrb()
                if (segment > lastSegment) {
                    edgeImpact()
                    view.flash()
                    lastSegment = segment
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (token != roamSequence || orb !== view) return
                    edgeImpact()
                    view.flash()
                    handler.postDelayed({
                        if (token != roamSequence || orb !== view || appVisible) return@postDelayed
                        view.laugh()
                        handler.postDelayed({
                            if (token != roamSequence || orb !== view || appVisible) return@postDelayed
                            view.mode = 0
                            animateToCorner(view, token, maxX, minY)
                        }, 1050L)
                    }, 350L)
                }
            })
            start()
        }
    }

    private fun edgeImpact() {
        try {
            val vibrator = getSystemService(VIBRATOR_SERVICE) as? Vibrator ?: return
            if (!vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 42, 35, 62), -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(110L)
            }
        } catch (_: Exception) { }
    }

    private fun animateToCorner(view: OrbView, token: Int, targetX: Int, targetY: Int) {
        if (token != roamSequence || orb !== view) return
        val sx = lp.x
        val sy = lp.y
        roamAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 620L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                if (token != roamSequence) return@addUpdateListener
                val f = it.animatedValue as Float
                lp.x = (sx + (targetX - sx) * f).toInt()
                lp.y = (sy + (targetY - sy) * f).toInt()
                updateOrb()
            }
            start()
        }
        view.flash()
    }

    // ---------- speech ----------
    private fun initSpeech() {
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.US
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) { handler.post { speaking = true; orb?.mode = 2 } }
                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                        handler.post { if (speaking) orb?.flash() }
                    }
                    override fun onDone(utteranceId: String?) { handler.post {
                        speaking = false
                        orb?.mode = if (listening) 1 else 0
                        if (listenAfterSpeech) { listenAfterSpeech = false; resumeWakeAfterSpeech = false; listen() }
                        else if (resumeWakeAfterSpeech && wakeModeEnabled) { resumeWakeAfterSpeech = false; handler.postDelayed({ startWakeListening() }, 350) }
                    } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { handler.post {
                        speaking = false; orb?.mode = 0
                        if (wakeModeEnabled) handler.postDelayed({ startWakeListening() }, 700)
                    } }
                })
                handler.post { say("I'm here. Say $wakeWord whenever you need me.") }
            }
        }
    }

    private fun say(text: String, thenListen: Boolean = false) {
        if (!ttsReady) return
        if (listening) stopRecognizer() // Never let the microphone transcribe VYREN's own reply.
        listenAfterSpeech = thenListen
        resumeWakeAfterSpeech = !thenListen && wakeModeEnabled
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "vyren-" + UUID.randomUUID())
    }

    private fun onTap() {
        lastInteraction = SystemClock.elapsedRealtime()
        when {
            speaking -> { tts?.stop(); speaking = false; resumeWakeAfterSpeech = false; orb?.mode = 0; startWakeListening() }
            else -> listen()
        }
    }

    private fun stopRecognizer() {
        recognitionGeneration++
        listening = false
        wakeMonitoring = false
        commandCapture = false
        try { recognizer?.cancel() } catch (_: Exception) {}
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        orb?.mode = 0
    }

    private fun createRecognizer(): SpeechRecognizer? {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return null
        return try {
            if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this))
                SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            else SpeechRecognizer.createSpeechRecognizer(this)
        } catch (_: Exception) { null }
    }

    private fun recognitionIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
    }

    private fun startRecognition(forWakeWord: Boolean) {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            listening = false
            orb?.mode = 0
            return
        }
        stopRecognizer()
        val sr = createRecognizer()
        if (sr == null) {
            if (forWakeWord) handler.postDelayed({ startWakeListening() }, 4000)
            else say("No speech recognition service is installed.")
            return
        }
        recognizer = sr
        val generation = recognitionGeneration
        wakeMonitoring = forWakeWord
        commandCapture = !forWakeWord
        wakeTriggered = false
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { if (generation != recognitionGeneration) return; listening = true; orb?.mode = 1 }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { if (rmsdB > 2f) orb?.flash() }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                if (generation != recognitionGeneration || !forWakeWord || wakeTriggered) return
                val phrase = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                val command = commandAfterWakeWord(phrase)
                // Trigger early only for a wake-word-only phrase; wait for final results before acting on a command.
                if (command != null && command.isBlank()) handler.post { onWakeWordHeard("") }
            }
            override fun onError(error: Int) {
                if (generation != recognitionGeneration) return
                listening = false
                try { recognizer?.destroy() } catch (_: Exception) {}
                recognizer = null
                orb?.mode = 0
                if (forWakeWord && wakeModeEnabled) {
                    val delay = wakeRetryMs
                    wakeRetryMs = (wakeRetryMs * 1.6).toLong().coerceAtMost(6000L)
                    handler.postDelayed({ startWakeListening() }, delay)
                } else if (!forWakeWord && error != SpeechRecognizer.ERROR_CLIENT) {
                    say(if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) "I need microphone permission." else "I didn't catch that. Say $wakeWord and try again.")
                }
            }
            override fun onResults(results: Bundle?) {
                if (generation != recognitionGeneration) return
                listening = false
                try { recognizer?.destroy() } catch (_: Exception) {}
                recognizer = null
                orb?.mode = 0
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (forWakeWord) {
                    val command = commandAfterWakeWord(spoken)
                    if (command != null) onWakeWordHeard(command)
                    else if (wakeModeEnabled) handler.postDelayed({ startWakeListening() }, 250)
                } else if (spoken.isNotBlank()) {
                    handleCommand(spoken)
                } else {
                    say("I didn't catch that.")
                }
            }
        })
        try {
            listening = true
            orb?.mode = 1
            sr.startListening(recognitionIntent())
        } catch (_: Exception) {
            listening = false
            try { sr.destroy() } catch (_: Exception) {}
            recognizer = null
            if (forWakeWord && wakeModeEnabled) handler.postDelayed({ startWakeListening() }, 1800)
            else say("I couldn't start listening.")
        }
    }

    private fun commandAfterWakeWord(spoken: String): String? {
        if (spoken.isBlank()) return null
        val escaped = Regex.escape(wakeWord)
        val match = Regex("(?:^|\\b)(?:hey\\s+|okay?\\s+)?$escaped\\b[\\s,.:;!?-]*", RegexOption.IGNORE_CASE).find(spoken)
            ?: return null
        return spoken.substring(match.range.last + 1).trim().trimStart(',', '.', '!', '?', ':', ';')
    }

    private fun onWakeWordHeard(command: String) {
        if (wakeTriggered) return
        wakeTriggered = true
        stopRecognizer()
        wakeRetryMs = 900L
        lastInteraction = SystemClock.elapsedRealtime()
        orb?.flash()
        if (command.isNotBlank()) handleCommand(command)
        else say("I'm listening. Go ahead.", thenListen = true)
    }

    private fun startWakeListening() {
        if (!wakeModeEnabled || speaking || serviceDestroyed) return
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        startRecognition(true)
    }

    private fun listen() {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            say("I need microphone permission. Open VYREN and allow it in Android settings.")
            openVyren()
            return
        }
        startRecognition(false)
    }

    // ---------- commands ----------
    private fun has(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun handleCommand(raw: String) {
        lastInteraction = SystemClock.elapsedRealtime()
        val t = raw.lowercase(Locale.US).trim().trimEnd('.', '!', '?', ',')
        val waiting = pending
        if (waiting != null) {
            pending = null
            if (Regex("^(yes|yeah|yep|yup|sure|ok|okay|go ahead|do it|please do|confirm|send it|call).*").matches(t)) { waiting(); return }
            if (Regex("^(no|nope|nah|cancel|stop|don't|do not|never mind).*").matches(t)) { say("Okay, cancelled."); return }
        }
        if (tryLocalCommand(t)) return
        askAi(raw)
    }

    private fun tryLocalCommand(t: String): Boolean {
        Regex("^(?:please )?(?:text|sms|send (?:a )?(?:text|message|sms) to|message) (.+?) (?:saying|that says|say|with the message|:) (.+)$").find(t)?.let {
            textContact(it.groupValues[1].trim(), it.groupValues[2].trim()); return true
        }
        Regex("^(?:please )?(?:call|ring|phone|dial) (?:up )?(.+)$").find(t)?.let { callContact(it.groupValues[1].trim()); return true }
        Regex("^remind me (?:in|after) (.+?) (?:to|about|that) (.+)$").find(t)?.let {
            val sec = parseSeconds(it.groupValues[1])
            if (sec == null) say("How long from now?") else remindIn(sec, it.groupValues[2]); return true
        }
        Regex("^remind me (?:to|about) (.+?) (?:in|after) (.+)$").find(t)?.let {
            val sec = parseSeconds(it.groupValues[2])
            if (sec == null) say("How long from now?") else remindIn(sec, it.groupValues[1]); return true
        }
        Regex("(?:set|start)(?: a| an)? ?(?:timer|countdown)(?: for)? (.+)|^timer(?: for)? (.+)").find(t)?.let {
            val spec = if (it.groupValues[1].isNotEmpty()) it.groupValues[1] else it.groupValues[2]
            val sec = parseSeconds(spec)
            if (sec == null) say("For how long?") else startTimer(sec); return true
        }
        Regex("(?:set (?:an )?alarm|wake me(?: up)?)(?: for| at)? (\\d{1,2})(?::(\\d{2}))? ?(a\\.?m\\.?|p\\.?m\\.?)?").find(t)?.let {
            var h = it.groupValues[1].toInt()
            val m = it.groupValues[2].ifEmpty { "0" }.toInt()
            val ap = it.groupValues[3].replace(".", "")
            if (ap == "pm" && h < 12) h += 12
            if (ap == "am" && h == 12) h = 0
            if (h in 0..23 && m in 0..59) startAlarm(h, m) else say("That doesn't look like a time.")
            return true
        }
        if (t.contains("flashlight") || t.contains("torch")) { setTorch(!(t.contains(" off") || t.contains("disable"))); return true }
        if (t.contains("volume") || t.contains("louder") || t.contains("quieter")) {
            val am = getSystemService(AudioManager::class.java)
            when {
                t.contains("max") || t.contains("full") -> am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), AudioManager.FLAG_SHOW_UI)
                t.contains("up") || t.contains("louder") || t.contains("raise") || t.contains("increase") -> repeat(2) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }
                else -> repeat(2) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
            }
            say("Done.")
            return true
        }
        if (t.contains("wifi") || t.contains("wi-fi") || t.contains("wi fi")) { openSettingsScreen(Settings.ACTION_WIFI_SETTINGS, "Here are the Wi-Fi settings. Android makes you tap the switch yourself."); return true }
        if (t.contains("bluetooth")) { openSettingsScreen(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth settings, coming up."); return true }
        if (t.contains("brightness") || t.contains("display settings")) { openSettingsScreen(Settings.ACTION_DISPLAY_SETTINGS, "Display settings. Android keeps brightness to itself, so you do the sliding."); return true }
        if (t.contains("battery")) { say(batteryLine()); return true }
        Regex("^play (.+?) on youtube$").find(t)?.let { openUrl("https://www.youtube.com/results?search_query=" + Uri.encode(it.groupValues[1]), "Searching YouTube for ${it.groupValues[1]}."); return true }
        Regex("^(?:search(?: for)?|google|look up) (.+)$").find(t)?.let { openUrl("https://www.google.com/search?q=" + Uri.encode(it.groupValues[1]), "Searching for ${it.groupValues[1]}."); return true }
        Regex("^(?:navigate to|directions to|take me to|where is) (.+)$").find(t)?.let { openUrl("geo:0,0?q=" + Uri.encode(it.groupValues[1]), "Finding ${it.groupValues[1]} on the map."); return true }
        Regex("^(?:please )?(?:open|launch|start|run) (?:the )?(.+?)(?: app)?$").find(t)?.let { openApp(it.groupValues[1]); return true }
        if (t.contains("what time")) { say("It's " + SimpleDateFormat("h:mm a", Locale.US).format(Date()) + "."); return true }
        if (t.contains("what day") || t.contains("the date") || t.contains("today's date")) { say("It's " + SimpleDateFormat("EEEE d MMMM", Locale.US).format(Date()) + "."); return true }
        if (t.contains("unmute") || t.contains("talk to me") || t.contains("be chatty")) { muted = false; refreshNotification(); say("Finally. I was running out of things to mutter to myself."); return true }
        if (t.contains("quiet") || t.contains("be silent") || t.contains("shut up") || t.contains("stop talking")) { muted = true; refreshNotification(); say("Fine. Sulking silently. Tap me when you miss me."); return true }
        if (t.contains("dance") || t.contains("wander") || t.contains("roam") || t.contains("move around")) { say("Fine. A little exercise."); roam(); return true }
        if (t.contains("stop floating") || t.contains("turn yourself off") || t == "exit") { say("Switching off. I'll be in the dark, alone, thinking about what you said."); handler.postDelayed({ stopSelf() }, 3500); return true }
        if (!NativeAi.hasKey(this)) {
            if (t.contains("joke") || t.contains("make me laugh")) { say(jokes.random()); return true }
            if (t == "hello" || t == "hi" || t == "hey") { say(pesterLines().random()); return true }
            say("My brain isn't plugged in yet. Add an AI key in my app settings and I'll talk your ear off. Until then I can open apps, call, text, set timers and use the torch.")
            return true
        }
        return false
    }

    // ---------- AI brain ----------
    private fun deviceContext(): String {
        val now = SimpleDateFormat("EEEE h:mm a", Locale.US).format(Date())
        return "It is $now. " + batteryLine()
    }

    private fun cleanForSpeech(s: String) = s.replace(Regex("[*#`_~]"), "").replace(Regex("\\s+"), " ").trim()

    private fun askAi(text: String) {
        if (busyAi) { say("One thing at a time. I'm still thinking."); return }
        busyAi = true
        orb?.flash()
        val hist = ArrayList(history)
        val context = deviceContext()
        Thread {
            val result = runCatching { NativeAi.ask(applicationContext, hist, text, context) }
            handler.post {
                busyAi = false
                result.onSuccess { reply ->
                    val clean = cleanForSpeech(reply)
                    history.add(Pair(text, clean))
                    while (history.size > 6) history.removeAt(0)
                    say(clean)
                }.onFailure { e ->
                    say("My brain hiccuped. " + (e.message ?: "Unknown error").take(110))
                }
            }
        }.start()
    }

    private fun aiPester() {
        if (busyAi) return
        busyAi = true
        val context = deviceContext()
        Thread {
            val result = runCatching {
                NativeAi.ask(applicationContext, emptyList(), "Say one short, funny, unprompted remark to your owner, like a needy cheeky pet orb who just wants attention. One sentence only.", context)
            }
            handler.post {
                busyAi = false
                result.onSuccess { reply -> if (!muted && !appVisible && !listening && !speaking) { say(cleanForSpeech(reply)); orb?.flash() } }
            }
        }.start()
    }

    // ---------- pet personality ----------
    private fun batteryLine(): String {
        val pct = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val status = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return "Battery is at $pct percent" + (if (charging) " and charging." else ".")
    }

    private fun batteryPercent(): Int =
        getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

    private val jokes = listOf(
        "I told my laptop I needed a break. It froze, which felt a bit pointed.",
        "Why do programmers prefer dark mode? Because light attracts bugs.",
        "I tried to catch some fog earlier. I mist.",
        "A SQL query walks into a bar, sees two tables and asks: may I join you?"
    )

    private fun pesterLines(): List<String> {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val lines = ArrayList<String>(listOf(
            "Psst. Still here. Still purple. Still ignored.",
            "I've been floating for ages. Nobody asked how I am.",
            "Quick question: have you drunk any water today? No? Thought so.",
            "I'm bored. Give me a task. Any task. Even a silly one.",
            "I just did a lap of your screen. You didn't even notice.",
            "Hello. This is your orb. I'm calling to say nothing important.",
            "If you open something, I'll pretend it was my idea.",
            "I'm a glowing ball with feelings. Mostly hunger for attention.",
            "Tap me. Go on. I dare you.",
            "I can open apps, make calls and set timers. I'm basically a genius with no hands."
        ))
        if (h >= 22 || h < 5) lines.add("It's late. Shouldn't you be asleep? Not that I sleep. I'm a ball.")
        if (h in 5..9) lines.add("Morning. Be nice to me, I haven't had my first charge.")
        if (SystemClock.elapsedRealtime() - lastInteraction > 30 * 60000L) {
            lines.add("It's been ages since you talked to me. I'm not sulking. I'm just very quiet. Loudly.")
            lines.add("Remember me? Purple orb? Lives on your screen?")
        }
        try { if (batteryPercent() <= 20) lines.add("I'm at ${batteryPercent()} percent. Feed the charger or I go dark, dramatically.") } catch (_: Exception) {}
        return lines
    }

    private fun pester() {
        if (muted || appVisible || listening || speaking) return
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (h < 5) return
        if (NativeAi.hasKey(this) && Random.nextInt(3) == 0) { aiPester(); return }
        say(pesterLines().random())
        orb?.flash()
        if (Random.nextBoolean()) roam()
    }

    // ---------- calls and texts ----------
    private fun variants(name: String): List<String> {
        val n = norm(name)
        val groups = listOf(
            listOf("mum", "mom", "mummy", "mommy", "mother", "mama", "ma"),
            listOf("dad", "daddy", "father", "papa", "pa")
        )
        for (g in groups) if (n in g) return g
        return listOf(n)
    }

    private fun findContact(name: String): Pair<String, String>? {
        val want = variants(name)
        val rows = ArrayList<Pair<String, String>>()
        val cursor = contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        ) ?: return null
        cursor.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0) ?: continue
                val num = c.getString(1) ?: continue
                rows.add(Pair(n, num))
            }
        }
        return rows.firstOrNull { r -> want.any { norm(r.first) == it } }
            ?: rows.firstOrNull { r -> want.any { norm(r.first).startsWith(it) } }
            ?: rows.firstOrNull { r -> want.any { it.length >= 3 && norm(r.first).contains(it) } }
    }

    private fun resolveContact(name: String): Pair<String, String>? {
        val digits = name.replace(" ", "")
        if (Regex("^\\+?[0-9]{5,15}$").matches(digits)) return Pair(digits, digits)
        if (!has(Manifest.permission.READ_CONTACTS)) {
            say("I need contacts permission to find people. Open my app and start the orb again to allow it.")
            return null
        }
        val hit = findContact(name)
        if (hit == null) say("I couldn't find $name in your contacts.")
        return hit
    }

    private fun callContact(name: String) {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            say("This tablet can't place phone calls. I can open WhatsApp if you like.")
            return
        }
        val hit = resolveContact(name) ?: return
        pending = { doCall(hit.second, hit.first) }
        say("Call ${hit.first}? Say yes to confirm.", true)
    }

    private fun doCall(number: String, label: String) {
        say("Calling $label.")
        handler.postDelayed({
            val action = if (has(Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL
            try { startActivity(Intent(action, Uri.parse("tel:" + Uri.encode(number))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (e: Exception) { say("Android wouldn't let me place that call.") }
        }, 1200)
    }

    private fun textContact(name: String, body: String) {
        val hit = resolveContact(name) ?: return
        pending = { doText(hit.second, hit.first, body) }
        say("Send \"$body\" to ${hit.first}? Say yes to confirm.", true)
    }

    private fun doText(number: String, label: String, body: String) {
        val canSend = has(Manifest.permission.SEND_SMS) && packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        if (canSend) {
            try {
                val sms: SmsManager? = if (Build.VERSION.SDK_INT >= 31) getSystemService(SmsManager::class.java) else SmsManager.getDefault()
                if (sms == null) { say("This tablet can't send texts."); return }
                sms.sendMultipartTextMessage(number, null, sms.divideMessage(body), null, null)
                say("Sending it to $label now.")
                return
            } catch (e: Exception) { /* fall through to the messages app */ }
        }
        try {
            startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))).putExtra("sms_body", body).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            say("I've opened your messages with the text ready. Tap send.")
        } catch (e: Exception) { say("I couldn't send that text.") }
    }

    // ---------- timers, alarms, reminders ----------
    private fun parseSeconds(s: String): Int? {
        if (s.contains("half an hour") || s.contains("half hour")) return 1800
        val words = mapOf("a" to 1.0, "an" to 1.0, "one" to 1.0, "two" to 2.0, "three" to 3.0, "four" to 4.0, "five" to 5.0,
            "six" to 6.0, "seven" to 7.0, "eight" to 8.0, "nine" to 9.0, "ten" to 10.0, "fifteen" to 15.0, "twenty" to 20.0, "thirty" to 30.0)
        val m = Regex("(\\d+(?:\\.\\d+)?|a|an|one|two|three|four|five|six|seven|eight|nine|ten|fifteen|twenty|thirty)\\s*(second|sec|minute|min|hour|hr)").find(s) ?: return null
        val n = m.groupValues[1].toDoubleOrNull() ?: words[m.groupValues[1]] ?: return null
        val unit = m.groupValues[2]
        val mult = if (unit.startsWith("s")) 1 else if (unit.startsWith("m")) 60 else 3600
        return (n * mult).toInt().coerceAtLeast(1)
    }

    private fun human(sec: Int): String = when {
        sec < 60 -> "$sec seconds"
        sec < 3600 -> (sec / 60).toString() + (if (sec / 60 == 1) " minute" else " minutes")
        else -> (sec / 3600).toString() + (if (sec / 3600 == 1) " hour" else " hours")
    }

    private fun startTimer(sec: Int) {
        try {
            startActivity(Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, sec)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "VYREN timer")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            say("Timer set for ${human(sec)}.")
        } catch (e: Exception) {
            say("I couldn't reach the clock app, so I'll shout when ${human(sec)} are up.")
        }
        handler.postDelayed({ say("Time's up. Your ${human(sec)} are over."); orb?.flash() }, sec * 1000L)
    }

    private fun startAlarm(hour: Int, minute: Int) {
        try {
            startActivity(Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "VYREN alarm")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            say("Alarm set for " + String.format(Locale.US, "%d:%02d", hour, minute) + ".")
        } catch (e: Exception) { say("I couldn't reach the clock app to set that alarm.") }
    }

    private fun remindIn(sec: Int, what: String) {
        say("Okay. I'll remind you in ${human(sec)}. Don't make me remind you that I reminded you.")
        handler.postDelayed({ say("Reminder. $what."); orb?.flash() }, sec * 1000L)
    }

    // ---------- device controls ----------
    private fun setTorch(on: Boolean) {
        try {
            val cm = getSystemService(CameraManager::class.java)
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            if (id == null) { say("This tablet has no flashlight. Tragic."); return }
            cm.setTorchMode(id, on)
            say(if (on) "Torch on. Try not to walk into anything." else "Torch off.")
        } catch (e: Exception) { say("I couldn't control the torch.") }
    }

    private fun openSettingsScreen(action: String, spoken: String) {
        try { startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); say(spoken) }
        catch (e: Exception) { say("I couldn't open that screen.") }
    }

    private fun openUrl(url: String, spoken: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); say(spoken) }
        catch (e: Exception) { say("I couldn't open that.") }
    }

    private fun norm(s: String) = s.lowercase(Locale.US).filter { it.isLetterOrDigit() }

    private fun openApp(name: String) {
        val want = norm(name)
        if (want.isEmpty()) { say("Which app?"); return }
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0).map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        val hit = apps.firstOrNull { norm(it.first) == want }
            ?: apps.firstOrNull { norm(it.first).contains(want) }
            ?: apps.firstOrNull { want.contains(norm(it.first)) && norm(it.first).length >= 4 }
        if (hit == null) { say("I couldn't find an app called $name."); return }
        val intent = pm.getLaunchIntentForPackage(hit.second)
        if (intent == null) { say("I can't launch ${hit.first}."); return }
        say("Opening ${hit.first}.")
        handler.postDelayed({
            try { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (e: Exception) { say("Android wouldn't let me open ${hit.first}.") }
        }, 900)
    }

    private fun openVyren() {
        try { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) } catch (_: Exception) {}
    }

    // ---------- notification ----------
    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "VYREN hovering companion", NotificationManager.IMPORTANCE_LOW))
        val openPi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stopPi = PendingIntent.getService(this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val mutePi = PendingIntent.getService(this, 2, Intent(this, OverlayService::class.java).setAction(ACTION_MUTE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("VYREN companion is active")
            .setContentText(if (muted) "Quiet mode is on" else "Listening for ‘$wakeWord’ · tap the bot to speak")
            .setContentIntent(openPi)
            .addAction(0, if (muted) "Unmute" else "Quiet", mutePi)
            .addAction(0, "Stop", stopPi)
            .setOngoing(true)
            .build()
    }

    private fun refreshNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }
}
