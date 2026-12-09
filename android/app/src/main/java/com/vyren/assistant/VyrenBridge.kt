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
    fun startFloating() = activity.startFloatingFlow()

    @JavascriptInterface
    fun stopFloating() = activity.stopFloatingFlow()

    @JavascriptInterface
    fun isFloating(): Boolean = OverlayService.instance != null

    @JavascriptInterface
    fun setAiConfig(provider: String, key: String, model: String) =
        NativeAi.save(activity.applicationContext, provider, key, model)
}
