package com.vyren.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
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
        launchFloatingService(ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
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

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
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

    internal fun startFloatingFlow() {
        runOnUiThread {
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
            else launchFloatingService(true)
        }
    }

    private fun launchFloatingService(micGranted: Boolean) {
        try {
            ContextCompat.startForegroundService(this, Intent(this, OverlayService::class.java))
            notifyJs("onFloatingStatus", if (micGranted) "Floating orb is ON. Press Home or open another app to see it." else "Floating orb is ON, but microphone is not allowed, so it can float and talk but not listen.")
        } catch (e: Exception) {
            notifyJs("onFloatingStatus", "Could not start the floating orb: " + (e.message ?: "unknown error"))
        }
    }

    internal fun stopFloatingFlow() {
        runOnUiThread {
            stopService(Intent(this, OverlayService::class.java))
            notifyJs("onFloatingStatus", "Floating orb is OFF.")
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
