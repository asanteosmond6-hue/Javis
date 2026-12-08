package com.vyren.assistant

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
 * Floating VYREN orb that lives above other apps while this foreground service runs.
 * It roams the screen, says hello now and then, listens when tapped, and opens apps by voice.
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
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var speaking = false
    private var muted = false

    private val roamTask = object : Runnable {
        override fun run() {
            roam()
            handler.postDelayed(this, Random.nextLong(20000, 45000))
        }
    }
    private val greetTask = object : Runnable {
        override fun run() {
            if (!muted && !appVisible && !listening && !speaking) say(greeting())
            handler.postDelayed(this, Random.nextLong(6 * 60000L, 12 * 60000L))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        try {
            val n = buildNotification()
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTIF_ID, n)
        } catch (e: Exception) { stopSelf(); return }

        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        addOrb()
        initSpeech()
        handler.postDelayed(roamTask, 15000)
        handler.postDelayed(greetTask, Random.nextLong(4 * 60000L, 8 * 60000L))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_MUTE -> { muted = !muted; refreshNotification() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        roamAnim?.cancel()
        try { recognizer?.destroy() } catch (_: Exception) {}
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
        try { orb?.let { wm.removeView(it) } } catch (_: Exception) {}
        orb = null
        super.onDestroy()
    }

    // ---------- orb window ----------
    private fun addOrb() {
        val dm = resources.displayMetrics
        val size = (104 * dm.density).toInt()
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

    private fun roam() {
        val view = orb ?: return
        if (appVisible || listening || speaking) return
        val dm = resources.displayMetrics
        val size = lp.width
        val minX = (dm.widthPixels * 0.03f).toInt()
        val maxX = dm.widthPixels - size - minX
        val minY = (dm.heightPixels * 0.10f).toInt()
        val maxY = dm.heightPixels - size - minY
        if (maxX <= minX || maxY <= minY) return
        val sx = lp.x; val sy = lp.y
        val tx = Random.nextInt(minX, maxX); val ty = Random.nextInt(minY, maxY)
        roamAnim?.cancel()
        roamAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val k = it.animatedValue as Float
                lp.x = (sx + (tx - sx) * k).toInt()
                lp.y = (sy + (ty - sy) * k).toInt()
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
                    override fun onDone(utteranceId: String?) { handler.post { speaking = false; orb?.mode = if (listening) 1 else 0 } }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { handler.post { speaking = false; orb?.mode = 0 } }
                })
                handler.post { say("I'm floating now. Tap me and say, open YouTube.") }
            }
        }
    }

    private fun say(text: String) {
        if (!ttsReady) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "vyren-" + UUID.randomUUID())
    }

    private fun onTap() {
        when {
            speaking -> { tts?.stop(); speaking = false; orb?.mode = 0 }
            listening -> { try { recognizer?.cancel() } catch (_: Exception) {}; listening = false; orb?.mode = 0 }
            else -> listen()
        }
    }

    private fun listen() {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            say("I need microphone permission. Opening VYREN so you can allow it.")
            openVyren()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { say("No speech recognition service is installed."); return }
        try {
            tts?.stop()
            recognizer?.destroy()
            val sr = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { listening = true; orb?.mode = 1 }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onError(error: Int) {
                    listening = false; orb?.mode = 0
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) say("I didn't catch that.")
                    else say("Speech recognition error $error.")
                }
                override fun onResults(results: Bundle?) {
                    listening = false; orb?.mode = 0
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (spoken.isBlank()) say("I didn't catch that.") else handleCommand(spoken)
                }
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
            listening = true; orb?.mode = 1
            sr.startListening(intent)
        } catch (e: Exception) {
            listening = false; orb?.mode = 0
            say("I couldn't start listening.")
        }
    }

    // ---------- commands ----------
    private fun handleCommand(raw: String) {
        val t = raw.lowercase(Locale.US).trim().trimEnd('.', '!', '?')
        val open = Regex("^(?:please )?(?:open|launch|start|run) (?:the )?(.+?)(?: app)?$").find(t)
        when {
            open != null -> openApp(open.groupValues[1])
            t.contains("joke") || t.contains("make me laugh") -> say(jokes.random())
            t.contains("what time") || t == "time" -> say("It's " + SimpleDateFormat("h:mm a", Locale.US).format(Date()) + ".")
            t.contains("unmute") || t.contains("talk to me") -> { muted = false; refreshNotification(); say("Back to chatty mode.") }
            t.contains("quiet") || t.contains("be silent") || t.contains("shut up") || t.contains("stop talking") -> { muted = true; refreshNotification(); say("Going quiet. I'll still answer when you tap me.") }
            t.contains("dance") || t.contains("move") || t.contains("wander") || t.contains("roam") -> { say("Fine. A little exercise."); roam() }
            t.contains("turn off") || t.contains("stop floating") || t.contains("exit") -> { say("Switching off. See you."); handler.postDelayed({ stopSelf() }, 2200) }
            t == "hello" || t == "hi" || t == "hey" || t.startsWith("hello ") || t.startsWith("hey ") -> say(greeting())
            else -> say("From up here I can open apps, tell jokes, and give the time. Long-press me to open VYREN for a full conversation.")
        }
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

    private val jokes = listOf(
        "I told my laptop I needed a break. It froze, which felt a bit pointed.",
        "Why do programmers prefer dark mode? Because light attracts bugs.",
        "I'd tell you a UDP joke, but you might not get it.",
        "I tried to catch some fog earlier. I mist.",
        "A SQL query walks into a bar, sees two tables and asks: may I join you?"
    )

    private fun greeting(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val part = when { h < 12 -> "morning"; h < 18 -> "afternoon"; else -> "evening" }
        return listOf(
            "Good $part. Still here, still purple.",
            "Quick hello. No emergency, I just got bored of floating.",
            "I've been drifting around for a while. Want me to open something?",
            "Just checking you haven't forgotten me. Carry on.",
            "Hi. Hydrate, perhaps. Then tell me what you need."
        ).random()
    }

    // ---------- notification ----------
    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "VYREN floating orb", NotificationManager.IMPORTANCE_LOW))
        val openPi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stopPi = PendingIntent.getService(this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val mutePi = PendingIntent.getService(this, 2, Intent(this, OverlayService::class.java).setAction(ACTION_MUTE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("VYREN is floating")
            .setContentText(if (muted) "Quiet mode: tap the orb to talk" else "Tap the orb to talk. Say: open YouTube")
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
