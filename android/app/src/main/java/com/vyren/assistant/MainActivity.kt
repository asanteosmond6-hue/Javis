package com.vyren.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.app.usage.UsageStatsManager
import android.app.usage.UsageEvents
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.common.api.ApiException
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private lateinit var bridge: VyrenBridge
    private lateinit var assetLoader: WebViewAssetLoader
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null
    private var pendingVoiceStart = false
    private var pendingGooglePurpose = "drive"
    private var pendingFloatingWakeWord = "vyren"

    private val googleAuthorizationLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) {
            val detail = when (result.resultCode) {
                RESULT_CANCELED -> "Google consent screen closed (RESULT_CANCELED). If you did not press Cancel, check the Android OAuth package name and signing SHA-1 for this build."
                else -> "Google authorization activity returned result ${result.resultCode}. Check the Android OAuth client configuration."
            }
            android.util.Log.w("VYREN-Google", detail)
            notifyJs("onNativeGoogleAuthorizationError", detail)
            return@registerForActivityResult
        }
        try {
            val authorization = Identity.getAuthorizationClient(this)
                .getAuthorizationResultFromIntent(result.data)
            val token = authorization.accessToken
            if (token.isNullOrBlank()) {
                notifyJs("onNativeGoogleAuthorizationError", "Google returned no access token")
            } else {
                notifyJs("onNativeGoogleAuthorization", token + "\n" + pendingGooglePurpose)
            }
        } catch (e: Exception) {
            val detail = googleErrorDetail(e)
            android.util.Log.e("VYREN-Google", detail, e)
            notifyJs("onNativeGoogleAuthorizationError", detail)
        }
    }

    private fun googleErrorDetail(error: Exception): String {
        val api = error as? ApiException
        return if (api != null) {
            "Google Play Services error ${api.statusCode}: ${api.message ?: "Authorization failed"}. Verify OAuth Android client package and SHA-1, enabled Drive/Calendar APIs, and test-user access."
        } else {
            "${error.javaClass.simpleName}: ${error.message ?: "Google authorization failed"}. Verify Google Play Services and OAuth Android client configuration."
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && pendingVoiceStart) startRecognizer()
        else notifyJs("onNativeRecognitionError", "Microphone permission was not granted")
        pendingVoiceStart = false
    }

    private val floatPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        launchFloatingService(ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED, pendingFloatingWakeWord)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(9, 6, 19)
        window.navigationBarColor = Color.rgb(9, 6, 19)
        window.decorView.systemUiVisibility = 0

        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.US
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = notifyJs("onNativeSpeechStart")
                    override fun onDone(utteranceId: String?) = notifyJs("onNativeSpeechDone")
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) = notifyJs("onNativeSpeechError", "Android text-to-speech failed")
                    override fun onError(utteranceId: String?, errorCode: Int) = notifyJs("onNativeSpeechError", "Android text-to-speech error $errorCode")
                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                        notifyJs("onNativeSpeechBoundary", (end - start).toString(), rawNumber = true)
                    }
                })
                runOnUiThread { if (::webView.isInitialized) webView.evaluateJavascript("window.onNativeVoicesReady && window.onNativeVoicesReady()", null) }
            }
        }

        assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView = WebView(this)
        webView.setBackgroundColor(Color.rgb(9, 6, 19))
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.databaseEnabled = true
        webView.settings.mediaPlaybackRequiresUserGesture = false
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = false
        webView.settings.javaScriptCanOpenWindowsAutomatically = false
        webView.settings.setSupportMultipleWindows(false)
        webView.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

        bridge = VyrenBridge(this)
        webView.addJavascriptInterface(bridge, "VyrenNative")
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                android.util.Log.d("VYREN-Web", "${message.message()} [${message.lineNumber()}]")
                return true
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val host = uri.host ?: return true
                if (host == TRUSTED_HOST || host == "appassets.androidplatform.net") return false
                if (uri.scheme == "https" || uri.scheme == "mailto" || uri.scheme == "tel") {
                    return try { startActivity(Intent(Intent.ACTION_VIEW, uri)); true } catch (_: Exception) { true }
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                currentPageUrl = url
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                currentPageUrl = url
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                currentPageUrl = url
                view.evaluateJavascript("window.VYREN_NATIVE_APP = true; window.onNativeVoicesReady && window.onNativeVoicesReady();", null)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                super.onReceivedError(view, request, error)
                if (request.isForMainFrame && !offlineFallbackLoaded) {
                    offlineFallbackLoaded = true
                    view.loadUrl("https://appassets.androidplatform.net/assets/www/jarvis.html")
                }
            }
        }
        setContentView(webView)
        if (savedInstanceState != null) webView.restoreState(savedInstanceState)
        else webView.loadUrl(START_URL)
    }

    private var offlineFallbackLoaded = false


    internal fun requestGoogleAuthorization(scopeList: String, purpose: String) {
        runOnUiThread {
            try {
                val allowedScopes = setOf(
                    "https://www.googleapis.com/auth/drive.file",
                    "https://www.googleapis.com/auth/calendar.events"
                )
                val requested = scopeList.split(",", " ", "\n")
                    .map { it.trim() }.filter { it in allowedScopes }.distinct()
                if (requested.isEmpty()) {
                    notifyJs("onNativeGoogleAuthorizationError", "No supported Google permission was requested")
                    return@runOnUiThread
                }
                pendingGooglePurpose = if (purpose == "calendar") "calendar" else "drive"
                val request = AuthorizationRequest.builder()
                    .setRequestedScopes(requested.map { Scope(it) })
                    .build()
                Identity.getAuthorizationClient(this)
                    .authorize(request)
                    .addOnSuccessListener { authorization ->
                        if (authorization.hasResolution()) {
                            val pending = authorization.pendingIntent
                            if (pending == null) {
                                notifyJs("onNativeGoogleAuthorizationError", "Google did not provide a permission screen")
                            } else {
                                googleAuthorizationLauncher.launch(
                                    IntentSenderRequest.Builder(pending.intentSender).build()
                                )
                            }
                        } else {
                            val token = authorization.accessToken
                            if (token.isNullOrBlank()) notifyJs("onNativeGoogleAuthorizationError", "Google returned no access token")
                            else notifyJs("onNativeGoogleAuthorization", token + "\n" + pendingGooglePurpose)
                        }
                    }
                    .addOnFailureListener { error ->
                        val detail = googleErrorDetail(error)
                        android.util.Log.e("VYREN-Google", detail, error)
                        notifyJs("onNativeGoogleAuthorizationError", detail)
                    }
            } catch (e: Exception) {
                val detail = googleErrorDetail(e)
                android.util.Log.e("VYREN-Google", detail, e)
                notifyJs("onNativeGoogleAuthorizationError", detail)
            }
        }
    }

    internal fun startFloatingFlow(wakeWord: String) {
        runOnUiThread {
            pendingFloatingWakeWord = wakeWord.trim().ifBlank { "vyren" }
            if (!Settings.canDrawOverlays(this)) {
                notifyJs("onFloatingStatus", "Allow \"Display over other apps\" for VYREN, then come back and tap Start again.")
                try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } catch (_: Exception) {}
                return@runOnUiThread
            }
            val wanted = ArrayList<String>()
            wanted.add(Manifest.permission.RECORD_AUDIO)
            wanted.add(Manifest.permission.READ_CONTACTS)
            wanted.add(Manifest.permission.CALL_PHONE)
            wanted.add(Manifest.permission.SEND_SMS)
            if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
            val missing = wanted.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isNotEmpty()) floatPermissionsLauncher.launch(missing.toTypedArray())
            else launchFloatingService(true, pendingFloatingWakeWord)
        }
    }

    private fun launchFloatingService(micGranted: Boolean, wakeWord: String) {
        try {
            val serviceIntent = Intent(this, OverlayService::class.java).putExtra("wake_word", wakeWord)
            ContextCompat.startForegroundService(this, serviceIntent)
            notifyJs("onFloatingStatus", if (micGranted) "VYREN is hovering and listening for ‘$wakeWord’. Keep the notification active; Android may pause listening under battery restrictions." else "VYREN is hovering, but microphone permission is off, so wake-word listening is unavailable.")
        } catch (e: Exception) {
            notifyJs("onFloatingStatus", "Could not start the hovering companion: " + (e.message ?: "unknown error"))
        }
    }

    internal fun updateWakeWord(wakeWord: String) {
        val clean = wakeWord.trim().ifBlank { "vyren" }
        getSharedPreferences("vyren_voice", MODE_PRIVATE).edit().putString("wake_word", clean).apply()
        OverlayService.instance?.setWakeWord(clean)
    }

    internal fun stopFloatingFlow() {
        runOnUiThread {
            stopService(Intent(this, OverlayService::class.java))
            notifyJs("onFloatingStatus", "VYREN companion is OFF.")
        }
    }

    override fun onStart() { super.onStart(); OverlayService.notifyAppVisible(true) }
    override fun onStop() { OverlayService.notifyAppVisible(false); super.onStop() }

    internal fun getNativeVoicesJson(): String {
        val arr = JSONArray()
        if (!ttsReady) return arr.toString()
        val list = tts?.voices ?: return arr.toString()
        val defaultName = tts?.defaultVoice?.name
        list.sortedWith(compareBy({ it.locale.toLanguageTag() }, { it.name })).forEach { voice ->
            arr.put(JSONObject().apply {
                put("name", voice.name)
                put("locale", voice.locale.toLanguageTag())
                put("default", voice.name == defaultName)
                put("quality", voice.quality)
                put("networkRequired", voice.isNetworkConnectionRequired)
            })
        }
        return arr.toString()
    }

    internal fun speakNative(text: String, voiceName: String, rate: Float, pitch: Float) {
        runOnUiThread {
            val engine = tts
            if (!ttsReady || engine == null) {
                notifyJs("onNativeSpeechError", "Android speech engine is not ready")
                return@runOnUiThread
            }
            if (voiceName.isNotBlank()) {
                val selected = engine.voices?.firstOrNull { it.name == voiceName }
                if (selected != null) engine.voice = selected
            }
            engine.setSpeechRate(rate.coerceIn(0.5f, 2f))
            engine.setPitch(pitch.coerceIn(0.5f, 2f))
            val utteranceId = "vyren-${UUID.randomUUID()}"
            val result = engine.speak(text.take(4000), TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            if (result == TextToSpeech.ERROR) notifyJs("onNativeSpeechError", "Android could not start speech")
        }
    }

    internal fun stopNativeSpeech() { runOnUiThread { tts?.stop(); notifyJs("onNativeSpeechDone") } }

    internal fun requestNativeVoiceInput() {
        runOnUiThread {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                notifyJs("onNativeRecognitionError", "No speech recognition service is installed")
                return@runOnUiThread
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                pendingVoiceStart = true
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else startRecognizer()
        }
    }

    private fun startRecognizer() {
        runOnUiThread {
            try {
                recognizer?.destroy()
                recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { sr ->
                    sr.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) = notifyJs("onNativeSpeechStartedListening")
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onError(error: Int) {
                            val message = when (error) {
                                SpeechRecognizer.ERROR_NO_MATCH -> "I didn't catch that. Tap the reactor and try again."
                                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech was detected."
                                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
                                else -> "Speech recognition error ($error)"
                            }
                            notifyJs("onNativeRecognitionError", message)
                        }
                        override fun onResults(results: Bundle?) {
                            val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val spoken = words?.firstOrNull().orEmpty()
                            if (spoken.isBlank()) notifyJs("onNativeRecognitionError", "No speech was recognized")
                            else notifyJs("onNativeSpeechResult", spoken)
                        }
                        override fun onPartialResults(partialResults: Bundle?) {
                            val words = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            notifyJs("onNativeSpeechPartial", words?.firstOrNull().orEmpty())
                        }
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                    }
                    sr.startListening(intent)
                }
            } catch (e: Exception) {
                notifyJs("onNativeRecognitionError", e.message ?: "Could not start speech recognition")
            }
        }
    }

    internal fun stopNativeVoiceInput() { runOnUiThread { try { recognizer?.cancel() } catch (_: Exception) {} } }


    internal fun openScreenAwarenessSettings() {
        runOnUiThread {
            try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            catch (_: Exception) { notifyJs("onNativeAccessError", "Could not open Accessibility settings") }
        }
    }

    internal fun screenAwarenessStatus(): String {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val component = "$packageName/${VyrenAccessibilityService::class.java.name}"
        return if (enabled.split(':').any { it.equals(component, true) }) "enabled" else "disabled"
    }

    internal fun getVisibleScreenText(): String {
        if (screenAwarenessStatus() != "enabled") return "Screen awareness is off. Enable VYREN Screen Awareness in Android Accessibility settings first."
        val age = System.currentTimeMillis() - VyrenAccessibilityService.latestUpdatedAt
        val text = VyrenAccessibilityService.latestVisibleText
        return if (text.isBlank() || age > 15_000L) "I do not have fresh screen text. Keep the screen open, wait a moment, and ask again." else text
    }

    internal fun openAppAwarenessSettings() {
        runOnUiThread {
            try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            catch (_: Exception) { notifyJs("onNativeAccessError", "Could not open Usage Access settings") }
        }
    }

    @Suppress("DEPRECATION")
    internal fun appAwarenessStatus(): String {
        val ops = getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
        val mode = ops.checkOpNoThrow("android:get_usage_stats", android.os.Process.myUid(), packageName)
        return if (mode == android.app.AppOpsManager.MODE_ALLOWED) "enabled" else "disabled"
    }

    internal fun getForegroundApp(): String {
        if (appAwarenessStatus() != "enabled") return "App awareness is off. Enable VYREN under Android Usage Access settings first."
        val manager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val end = System.currentTimeMillis()
        val events = manager.queryEvents(end - 60_000, end)
        val event = UsageEvents.Event()
        var top = ""
        var latest = 0L
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND && event.timeStamp >= latest) {
                latest = event.timeStamp
                top = event.packageName ?: ""
            }
        }
        if (top.isBlank()) return "I cannot identify the foreground app yet. Try again while the app is open."
        return try {
            val label = packageManager.getApplicationLabel(packageManager.getApplicationInfo(top, 0)).toString()
            "$label ($top)"
        } catch (_: Exception) { top }
    }

    // Cached on the UI thread: the JavaScript bridge runs on another thread, where WebView.getUrl() throws.
    @Volatile private var currentPageUrl: String = ""

    internal fun isLocalAssetPage(): Boolean =
        currentPageUrl.startsWith("https://appassets.androidplatform.net/assets/www/")

    internal fun notifyJs(function: String, value: String? = null, rawNumber: Boolean = false) {
        runOnUiThread {
            if (!::webView.isInitialized) return@runOnUiThread
            val arg = when {
                value == null -> ""
                rawNumber -> value
                else -> JSONObject.quote(value)
            }
            val call = if (value == null) "window.$function && window.$function()" else "window.$function && window.$function($arg)"
            webView.evaluateJavascript(call, null)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) { webView.saveState(outState); super.onSaveInstanceState(outState) }
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }
    override fun onDestroy() {
        try { recognizer?.destroy() } catch (_: Exception) {}
        tts?.stop(); tts?.shutdown()
        if (::webView.isInitialized) { webView.removeJavascriptInterface("VyrenNative"); webView.destroy() }
        super.onDestroy()
    }

    companion object {
        private const val TRUSTED_HOST = "asanteosmond6-hue.github.io"
        private const val START_URL = "https://appassets.androidplatform.net/assets/www/vyren.html"
    }
}
