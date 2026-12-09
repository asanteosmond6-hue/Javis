# VYREN --- PROJECT HANDOFF & BUILD INSTRUCTIONS

**Purpose:** This document is the single handoff brief for continuing
the user's personal AI assistant project in a new ChatGPT/Claude
conversation. Read it fully before asking questions or changing code.

## 1. Immediate instruction to the next AI

You are helping continue an existing personal AI assistant project. Its
intended final name is **VYREN**. The project previously used the name
**Jarvis** and already has an installable web-app/PWA prototype.

**Do not start from scratch and do not replace working code without
inspecting it first.** The user wants to preserve and upgrade the
existing project. Begin by asking the user to upload the existing
project files (or a ZIP of the project), then inspect the complete file
structure and source code. Explain what is already working, what is
incomplete, and propose a safe next step. Make changes incrementally and
provide complete updated files or a clearly installable build.

The user is working primarily on an **Android tablet identified as
SM1**. Previous device troubleshooting indicated Android 12. The tablet
was previously reported to have storage close to full and occasional
restarting; verify its current condition before heavy builds or repeated
installs.

Do not ask the user to repeat details already contained in this brief.
Ask only for information that is genuinely missing.

## 2. The user's vision for VYREN

VYREN is the user's personal AI assistant, inspired by the feel of a
capable cinematic AI assistant. The user described wanting it to:

-   Speak with a natural, human-like voice rather than a
    robotic-sounding one.
-   Have a distinct personality, a sense of humour, and the ability to
    crack jokes.
-   Feel like a helpful AI companion/friend while remaining respectful
    and transparent that it is an AI.
-   Listen for a wake word and respond when addressed, subject to
    Android/browser permissions and technical limits.
-   Ask for permission before carrying out actions that affect the phone
    or access protected data.
-   Open apps when asked, where Android permissions and available APIs
    allow it.
-   Help manage the phone through safe, explicitly authorised actions.
-   Have a small animated **arc-reactor-style core** on screen that
    feels alive and moves/pulses periodically.
-   Display a holographic-style response/visual effect when activated.
-   Be installable as an app with its own icon, not merely used as an
    ordinary browser page.
-   Be renameable/configurable by the user where practical.

The user specifically asked for the assistant to have a
behaviour/personality similar in feel to "Dexter" (as they described
it). Treat this as a broad inspiration for a witty, capable, confident
assistant; do not copy a protected character's exact dialogue or
identity.

The assistant should be called **VYREN**, not Jarvis, in the finished
product. Existing code may still use "Jarvis"; rename carefully after
inspecting dependencies and settings.

## 3. Visual direction

-   Main palette: **black / very dark navy with clean blue or cyan
    accents**.
-   The VYREN mark should be a simple, sharp **V** identity.
-   Arc reactor: compact circular core, layered rings, subtle cyan/blue
    light, periodic motion/pulsing.
-   Futuristic and polished, but not cluttered or excessively glowing.
-   The user prefers clean, simple design rather than an obviously
    AI-generated look.
-   Existing VYREN branding artwork is blue/black and uses a sharp V
    emblem. The user has a saved VYREN logo concept; ask for it or use
    the uploaded artwork if available in the new conversation.

## 4. Existing project: what is known

Screenshots from the user's Claude conversation show an existing project
called **Jarvis** and these shared files:

1.  `jarvis.html` --- main HTML application (shown as "Jarvis", Code ·
    HTML).
2.  `manifest.webmanifest` --- PWA manifest.
3.  `sw.js` --- service worker.
4.  `icon-192.png` --- app icon.
5.  `icon-512.png` --- app icon.

The screenshots showed a working/installable web-app prototype. The
previous assistant said it had been installed on the user's phone/tablet
with its own icon and no browser bar. A hologram-style visual with
spinning rings was described as appearing in the app when the wake word
is heard. The screen was kept awake while listening in the app. The app
also saved a local copy for faster reopening.

**Important:** These are screenshot-reported capabilities, not
independently verified source-code facts. Inspect the files before
relying on them.

### Known hosting address

The screenshots show the GitHub Pages site:

-   Origin: `https://asanteosmond6-hue.github.io`
-   App page: `https://asanteosmond6-hue.github.io/Javis/jarvis.html`

The project path uses `Javis` (capital J). Preserve exact casing unless
the repository is deliberately changed. Confirm the URL still works
before deploying.

## 5. Google integration and setup status

The user says the project is already linked to Google and related
services. Screenshots show Google Cloud setup work:

-   Google Cloud project name: `Jarvis`
-   Project ID shown: `jarvis-516920`
-   Google Drive API setup was part of the instructions.
-   OAuth consent screen configuration was created.
-   Audience was set to External in the setup instructions.
-   The instructions said to add the user's Gmail address as a test
    user.
-   A Web application OAuth Client ID was to be created.
-   The authorised JavaScript origin shown was exactly:
    `https://asanteosmond6-hue.github.io`
-   The OAuth instructions said to leave authorised redirect URIs empty
    for that particular flow.
-   The client ID was to be pasted into the app's Settings page, saved,
    then the user would sign in with Google.
-   A Drive API enablement step was explicitly mentioned.
-   The screenshots do not conclusively prove every Google step is
    complete.

**Treat Google connection status as "user reports linked / setup partly
documented; verify in code and on device."** Do not ask the user to
paste passwords, OAuth client secrets, refresh tokens, API keys, or
other private credentials into chat. If credentials are required,
explain how to configure them locally and securely. A public web app
must not contain a confidential client secret.

The project name and IDs above are not passwords, but still avoid
unnecessarily repeating them in public-facing output.

## 6. Technical limits already discussed

A previous explanation correctly noted that a web app/PWA has important
Android limitations:

-   A browser-based app generally cannot keep listening through its
    microphone after it is closed or when the screen is locked.
-   A PWA cannot freely display a floating overlay above other apps.
-   Android may suspend background web activity and microphone access.
-   Keeping the screen awake while the app is open does not provide true
    background listening.

If the user wants reliable background wake-word listening, lock-screen
operation, or a floating overlay over other apps, investigate a **native
Android application** (for example, Kotlin) or an appropriate Android
foreground-service architecture. Explain battery, microphone,
notification, permission, and Android-version restrictions. Do not
promise always-on listening or unrestricted phone control.

The PWA can still be a useful first version for the interface, voice
interaction while open, settings, and supported web capabilities. A
staged approach is preferred: preserve the working PWA, then add native
Android capabilities where justified.

## 7. Suggested development roadmap

Work in this order, adjusting after source-code inspection:

### Phase 1 --- Recover and understand

-   Obtain the five existing files or a ZIP of the whole repository.
-   Inspect all HTML, JavaScript, manifest, service-worker, and asset
    files.
-   Identify the current wake-word, voice, Google sign-in/Drive,
    settings, and storage implementations.
-   Check for errors and hard-coded secrets.
-   Create a backup before modifying anything.
-   Report what works and what does not.

### Phase 2 --- Rebrand Jarvis to VYREN

-   Update visible app name, page title, manifest name/short name,
    settings labels, and any relevant code references.
-   Preserve the existing GitHub Pages path and working install until a
    safe migration is planned.
-   Apply the black/navy and blue/cyan visual direction.
-   Add/refine the VYREN V mark and animated arc-reactor-style
    interface.

### Phase 3 --- Personality and conversation

-   Define a consistent, witty, helpful assistant personality.
-   Add natural conversational responses and safe humour.
-   Make the assistant identify itself as VYREN.
-   Keep the user in control; distinguish suggestions from actions.
-   Add memory only with clear user control and appropriate privacy
    protections.

### Phase 4 --- Voice

-   Review existing speech-to-text and text-to-speech implementation.
-   Improve voice quality and interaction flow.
-   Make microphone status visible.
-   Explain when the app is listening.
-   Handle permission denial and unsupported browsers gracefully.
-   Do not imply that a web app can listen after being closed or while
    locked.

### Phase 5 --- Approved device actions

-   Start with safe, explicit actions such as opening supported apps or
    launching permitted Android intents.
-   Ask for confirmation before sensitive or consequential actions.
-   Do not bypass Android permissions, security controls, or user
    consent.
-   Clearly communicate which actions require a native Android app.

### Phase 6 --- Google/Drive

-   Verify current OAuth configuration and Drive API state.
-   Confirm the exact OAuth flow and allowed origins.
-   Keep private credentials out of client-side code and chat.
-   Test sign-in, token handling, and Drive operations safely.
-   Do not assume that an OAuth setup step is complete just because a
    setup page was created.

### Phase 7 --- Native Android path

-   Decide whether the PWA is sufficient or whether a native Android
    companion/app is needed.
-   If native development is chosen, inspect tablet compatibility and
    available development environment first.
-   Plan foreground-service wake-word operation and any overlay feature
    within Android policy and permission requirements.
-   Build, install, and test in small steps.

### Phase 8 --- Test and release

-   Test on the actual SM1 tablet.
-   Check app installation, offline behaviour, voice permissions, Google
    sign-in, settings persistence, and error handling.
-   Check performance and storage use.
-   Provide clear installation/update instructions and a backup/rollback
    path.

## 8. How to work with this user

The user prefers: - Step-by-step guidance with simple, clear wording. -
One manageable step at a time when doing technical setup on the
tablet. - No unnecessary restarting or rebuilding. - Practical
instructions that match what is visible on the Android screen. - Honest
explanations of what is possible and what is not. - Preserving existing
work and avoiding destructive changes. - Help that continues from the
current project state rather than repeatedly asking them to explain
everything.

When a task requires multiple technical steps, guide the user through
one step and wait for the result before moving on, unless they
explicitly ask for all steps at once.

## 9. Immediate next action

**Ask the user to upload the existing project files.** Ideally they
should upload one ZIP containing the full project/repository. If they
only have the five shared files, ask for:

-   `jarvis.html`
-   `manifest.webmanifest`
-   `sw.js`
-   `icon-192.png`
-   `icon-512.png`

Then inspect them before proposing code changes. Also ask for any
additional JavaScript, CSS, configuration, or asset files if the HTML
references them.

Do not start by generating a replacement app. First recover and inspect
the existing project.

------------------------------------------------------------------------

## Short message to start the next AI chat

I am continuing my existing personal AI assistant project. Its final
name is VYREN. Read the attached VYREN Project Handoff document
completely and follow it as the project brief. I already have a
Jarvis-named installable PWA prototype with `jarvis.html`,
`manifest.webmanifest`, `sw.js`, `icon-192.png`, and `icon-512.png`,
hosted on GitHub Pages. I want to preserve and upgrade it, not rebuild
from scratch. My target device is my Android SM1 tablet. First ask me to
upload the actual project files or ZIP, inspect the code, explain the
current state, and then guide me through safe incremental improvements.
Do not ask me to repeat information already in the handoff document. Do
not expose or request passwords, OAuth client secrets, or private
tokens.


## 12. Native Google authorization update (v12 source)

The Android WebView now routes Drive and Calendar authorization through Google Play services `AuthorizationClient` rather than the browser-only Google Identity Services token client. The Web Client ID remains only for the hosted browser/PWA path. Android builds require an Android OAuth client registered for the exact application ID and signing-certificate SHA-1. The debug application ID is `com.vyren.assistant.debug`; release is `com.vyren.assistant`. Keep the signing key stable across GitHub Actions builds. The app requests Drive `drive.file` and Calendar `calendar.events` scopes separately. Native authorization supplies short-lived access tokens; it does not provide a separate Google profile sign-in screen.


## V14 final companion update (2026-12-09)

The current Android source includes the realistic cyan-eyed hovering robot asset in both the in-app home screen and the movable overlay. The native overlay service now supports a configurable hands-free wake nickname, preferring Android's on-device speech recognizer when available and falling back to the device's configured recognition provider. The user must start the foreground companion service and grant microphone, notification, and overlay permissions. This is not a dedicated low-power hardware hotword engine; continuous operation depends on Android/provider and battery policies.

Native Google authorization uses the Android authorization flow. The debug APK package is `com.vyren.assistant.debug` because Gradle applies `.debug` to the debug build. Register an Android OAuth client using that package name and the SHA-1 from the persistent GitHub Actions debug keystore. Keep the existing Web OAuth client for the hosted PWA only.
