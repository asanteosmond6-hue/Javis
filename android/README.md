# VYREN Android — final companion build

This is the native Android companion for the existing VYREN web app. It keeps the existing app and settings, uses the included realistic hovering robot artwork, and adds a foreground hands-free wake-word listener.

## What is included

- Existing VYREN web interface and local asset fallback.
- Realistic cyan-eyed hovering robot on the home screen and as the movable Android overlay.
- Native Android speech output and voice selection.
- Hands-free wake nickname monitoring while the foreground companion service is active. The nickname comes from Settings → Voice → Wake word (default: `vyren`). Say the nickname, then your request; for example, “Vyren, open YouTube.”
- Native on-device speech recognition is preferred when the device has an installed offline recognition model. If it does not, Android's configured recognition provider may need internet access. This is not a dedicated low-power hardware hotword engine.
- Google Drive and Calendar authorization through Android's native Google authorization flow. The web OAuth client remains for the hosted/PWA version only.
- Foreground notification and explicit microphone/overlay permissions. Tap the bot to speak manually; stop the companion from Settings to stop background listening.

## Google sign-in: correct Android setup

A **Web application OAuth client ID is not the Android client**. Keep the existing Web client ID for the GitHub Pages/PWA version, but create an additional **Android OAuth client** for this APK.

1. In Google Cloud Console, open APIs & Services → Credentials.
2. Create Credentials → OAuth client ID → **Android**.
3. For the APK produced by `assembleDebug`, enter this package name exactly:

   `com.vyren.assistant.debug`

4. Enter the **SHA-1 certificate fingerprint** printed by the GitHub Actions step named `Print debug signing SHA-1` (or equivalent). The workflow must restore the same cached debug keystore on every run; do not rotate/delete that keystore after registering the fingerprint.
5. Save the Android OAuth client. Do not paste a client secret into the app or into chat; Android OAuth clients do not use a client secret in the APK.
6. In the OAuth consent screen, ensure the account is allowed as a test user while the app is in Testing mode.
7. Enable Google Drive API. Enable Google Calendar API only if Calendar sync is wanted.
8. Rebuild and install the APK after the Android OAuth client is saved.

The release application ID (without the `.debug` suffix) is `com.vyren.assistant`. If a separately signed release APK is created later, create a second Android OAuth client using that package name and the release signing certificate's SHA-1.

The app requests only the Drive `drive.file` and Calendar `calendar.events` scopes. Drive sync creates/updates the VYREN data file; it does not request broad access to the user's entire Drive.

## Wake nickname and background operation

1. Open VYREN → Settings → Voice.
2. Set **Wake word** to a short, distinct nickname (for example `vyren`).
3. Open Settings → Device access and tap **Start hands-free companion**.
4. Allow microphone, notification, and “Display over other apps” permissions when Android asks.
5. Leave the VYREN foreground-service notification active. Say the nickname followed by a command.
6. To stop background listening, tap **Stop** in Device access or stop the service from its notification/system controls.

Android and the speech-recognition provider control background microphone availability, battery optimisation, and offline language models. Some devices pause or terminate long-running recognition. If wake detection is unreliable, check that an offline English speech model is installed (if supported), allow VYREN unrestricted battery use, and keep its foreground notification enabled. No app can guarantee uninterrupted wake-word listening on every Android device.

## Build

From the repository root:

```bash
cd android
gradle --no-daemon assembleDebug
```

APK output:

`android/app/build/outputs/apk/debug/app-debug.apk`

Recommended CI: Java 17, Gradle 8.9, Android compile SDK 35. The GitHub Actions workflow should print the debug keystore SHA-1 after restoring/creating the cached key and upload `app-debug.apk` as an artifact.

## Important permissions and safety

VYREN asks Android for microphone, overlay, contacts, calling, messaging, and notification permissions as needed. Sensitive actions such as placing a call or sending a message require spoken confirmation or handoff to the system app. Android may deny features on devices without telephony hardware. The companion's hands-free listener runs only while its visible foreground-service notification is active; it is not an invisible always-on recorder.
