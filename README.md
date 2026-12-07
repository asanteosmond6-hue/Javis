# VYREN v7 — Native Android Voice Preview

This is the first native Android companion scaffold for the existing VYREN v6 web app. It is an incremental extension, not a replacement for the PWA.

## Included in this preview

- Existing VYREN v6 interface, notes/tasks, AI-provider settings, Google/Drive/Calendar code, violet floating reactor and handoff document bundled under `app/src/main/assets/www/`.
- Android `WebView` shell that opens the existing GitHub Pages URL first and falls back to the bundled web app when the page cannot load.
- Native Android Text-to-Speech (TTS) voice list, voice selection, rate and pitch controls, stop-speaking support, and speech-progress callbacks that animate the reactor while Android TTS speaks.
- Native tap-to-talk speech recognition using Android's speech recognition service while the app is in the foreground.
- Runtime microphone permission prompt and clear error callbacks when permission or a recognition service is unavailable.
- Navigation restricted to the known VYREN GitHub Pages host and the local Android asset host; external HTTPS links open outside the WebView.

## Important limits — this is deliberate

- This is **source code**, not a compiled APK. Build it with Android Studio on a computer with Android SDK Platform 35 and JDK 17. This environment did not have the Android SDK/Gradle toolchain available, so no APK build or tablet installation is claimed.
- Tap-to-talk is foreground-only. There is no always-on microphone, background wake-word service, lock-screen listening, or overlay above other apps in this preview.
- Google sign-in/Drive/Calendar flows have not been validated inside Android WebView. Google may reject embedded WebView authentication. The bundled local/offline fallback also does not share the authorized GitHub Pages web origin. Keep using the existing PWA in Chrome for Google account setup until a native OAuth flow is implemented and tested.
- The native speech service and selected Android voice depend on the speech engines and voice packs installed on the tablet. Some voices may require a download or network connection.
- The recognizer may use the Android device's configured speech service; microphone access is requested only after the user taps the VYREN voice control.

## Build in Android Studio

1. Open Android Studio on a computer.
2. Choose **Open** and select this `android` folder (the folder containing `settings.gradle.kts`).
3. Allow Gradle sync. If Android Studio offers to install Android SDK Platform 35, accept it.
4. Connect the Android tablet with USB debugging enabled, or use an Android emulator.
5. Press **Run**. The debug app id is `com.vyren.assistant.debug`.
6. Tap VYREN's floating reactor or the Talk control. Grant microphone permission when Android asks. Choose an installed voice in Settings and press **Test voice**.

## Existing PWA remains intact

The PWA files in `app/src/main/assets/www/` are based on VYREN v6 and retain the existing storage keys. The native bridge is used only when the app is running inside this Android shell; normal Chrome/PWA operation continues to use browser speech services.

The hosted URL is kept unchanged: `https://asanteosmond6-hue.github.io/Javis/jarvis.html`.

## Rollback

The original v6 release ZIP and original Jarvis HTML backup are included in the top-level `release/` folder of the supplied bundle. Do not overwrite the GitHub Pages files until the native preview has been tested and the user explicitly chooses a deployment plan.
