package com.vyren.assistant

import android.webkit.JavascriptInterface

class VyrenBridge(private val activity: MainActivity) {
    @JavascriptInterface
    fun getVoices(): String = activity.getNativeVoicesJson()

    @JavascriptInterface
    fun speak(text: String, voiceName: String, rate: Float, pitch: Float) {
        activity.speakNative(text, voiceName, rate, pitch)
    }

    @JavascriptInterface
    fun stopSpeaking() = activity.stopNativeSpeech()

    @JavascriptInterface
    fun startVoiceInput() = activity.requestNativeVoiceInput()

    @JavascriptInterface
    fun stopVoiceInput() = activity.stopNativeVoiceInput()

    @JavascriptInterface
    fun startFloating(wakeWord: String) = activity.startFloatingFlow(wakeWord)

    @JavascriptInterface
    fun setWakeWord(wakeWord: String) = activity.updateWakeWord(wakeWord)

    @JavascriptInterface
    fun stopFloating() = activity.stopFloatingFlow()

    @JavascriptInterface
    fun isFloating(): Boolean = OverlayService.instance != null

    @JavascriptInterface
    fun openScreenAwarenessSettings() = activity.openScreenAwarenessSettings()

    @JavascriptInterface
    fun getScreenAwarenessStatus(): String = activity.screenAwarenessStatus()

    @JavascriptInterface
    fun getVisibleScreenText(): String = activity.getVisibleScreenText()

    @JavascriptInterface
    fun openAppAwarenessSettings() = activity.openAppAwarenessSettings()

    @JavascriptInterface
    fun getAppAwarenessStatus(): String = activity.appAwarenessStatus()

    @JavascriptInterface
    fun getForegroundApp(): String = activity.getForegroundApp()

    @JavascriptInterface
    fun authorizeGoogle(scopes: String, purpose: String) =
        activity.requestGoogleAuthorization(scopes, purpose)

    @JavascriptInterface
    fun setAiConfig(provider: String, key: String, model: String) {
        if (activity.isLocalAssetPage()) NativeAi.save(activity.applicationContext, provider, key, model)
    }

    @JavascriptInterface
    fun testAi(): String {
        if (!activity.isLocalAssetPage()) return "Test skipped: not on the local app page."
        val ctx = activity.applicationContext
        if (!NativeAi.hasKey(ctx)) return "No key is stored. The save did not keep it."
        return try {
            "Key works. VYREN says: " + NativeAi.ask(ctx, emptyList(), "Reply with the single word ready.", "", false).take(80)
        } catch (e: Exception) {
            "Key test failed: " + (e.message ?: e.javaClass.simpleName).take(300)
        }
    }

    /** "ok" = orb is carrying it out, "no" = not a phone command, "orb_off" = orb is not running. */
    @JavascriptInterface
    fun deviceCommand(text: String): String {
        if (!activity.isLocalAssetPage()) return "no"
        val svc = OverlayService.instance ?: return "orb_off"
        return if (svc.runFromApp(text)) "ok" else "no"
    }

    @JavascriptInterface
    fun getAiConfig(): String =
        if (activity.isLocalAssetPage()) NativeAi.configJson(activity.applicationContext) else "{}"
}
