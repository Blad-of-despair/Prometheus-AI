# Prometheus AI

**Prometheus AI** is a lightweight, multimodal Android AI assistant built with **Kotlin** and **Jetpack Compose (Material 3)**. Engineered to run smoothly on **32-bit (`armeabi-v7a`) 4 GB RAM devices** (such as the Samsung Galaxy J7 Max on Android 8) all the way up to **Android 16 (API 36)**, it combines cloud AI chat, live screen-aware voice assistance, private OpenAI-compatible LLM routing, and **100% offline local device controls**.

---

## Key Features

### 1. Multimodal AI Chat & Model Switching
- **Streaming Cloud AI Chat** powered by Firebase AI Logic with selectable models (`Gemini 4 Hydrogen`, `Gemini 3.8 Flash`, `Gemini 3.5 Flash-Lite`, and `Gemini 4 Argon`) plus automatic transient-error fallback.
- **Private / Custom LLM Providers (OpenAI-Compatible):** Connect your own endpoints (such as **OmniRoute**, OpenRouter, Groq, or self-hosted servers) with custom base URLs, API keys, and model IDs directly from the model switcher.
- **Photo & Document Analysis:** Zero-permission file and photo pickers supporting images, PDFs, DOCX, TXT, CSV, JSON, code files, audio, and video attachments.
- **AI Image Creation & Editing:** Switch between *Ask & Analyze* and *Create / Edit Image* modes, preview generated images in-chat, remix them with follow-up prompts, and save them to device storage without broad storage permissions.

### 2. Hands-Free Live Screen & Floating Orb Companion
- **Live Screen Sharing (`MediaProjection`):** Stream scaled `480p Fast` or `720p Crisp` screen frames so Prometheus can see what is on your screen and answer spoken questions about it.
- **Auto-Narrate Loop:** Detects visual screen changes (`16x16` luma delta) and narrates updates aloud via Text-to-Speech on a configurable interval.
- **Draggable Floating Orb & Mini-HUD:** Lightweight native `WindowManager` overlay that floats over Chrome, YouTube, Settings, or any other app with quick Mute, Auto-Narrate, and Stop controls.
- **Continuous Hands-Free Voice Engine:** Built on Android `SpeechRecognizer` + `TextToSpeech` with customizable speech rate.

### 3. System Digital Assistant (Home-Button Long-Press Pop-Up)
- Registers as an Android **Default Digital Assistant App** (`VoiceInteractionService` + `ACTION_ASSIST`).
- Long-pressing the Home button opens a translucent **Assist Pop-Up** over any active app for quick voice or text prompts, offline device commands, or one-tap screen sharing.

### 4. Offline Local Device Controls
All device actions are intercepted locally by `DeviceActionEngine` **before** calling any cloud model — **executing these commands requires zero internet**:
- **Phone Calls by Name or Number:** Say or type `"call Mom"`, `"call Abhishek"`, or `"call 9235073789"` (supports spoken digits; uses direct `ACTION_CALL` when permitted or falls back to zero-permission `ACTION_DIAL`).
- **Open Installed Apps by Name:** Fuzzy-matches installed launcher apps and system shortcuts (e.g., `"open Settings"`, `"open YouTube"`, `"open WhatsApp"`, `"open Camera"`).
- **Flashlight / Torch On & Off:** Direct `CameraManager.setTorchMode()` toggle (zero permissions, 100% offline).
- **Wi-Fi On & Off:** Direct `WifiManager.setWifiEnabled()` toggle on Android 8–9, and opens the system Wi-Fi Settings Panel on Android 10+.
- **Location / GPS:** Opens Android Location Settings directly (`"turn on/off location"`, `"open location"`) and reports GPS status or last known coarse coordinates (`"where am I"`, `"check location"`).

### 5. Cloud Sync, Accounts & Device Tuning
- **Google Sign-In & Firestore Sync:** Conversation history across Chat, Live Screen, and Assist Pop-Up syncs per user via Jetpack `CredentialManager` + Firebase Auth + Cloud Firestore, with an in-app **Log Out** menu.
- **Device Setup Dashboard:** Live hardware diagnostics (Android version, ABI, available RAM), one-tap runtime permission cards (Overlay, Microphone, Contacts, Phone Calling, Location, Notifications), capture resolution toggle (`480p` vs. `720p`), Auto-Narrate interval slider, and TTS speed control.

---

## Offline vs. Internet Requirements

| Feature | Requires Internet? | Notes |
|---|---|---|
| **Flashlight On / Off** | No (100% offline) | Uses `CameraManager.setTorchMode` directly |
| **Wi-Fi On / Off** | No (100% offline) | Direct toggle on Android 8–9; Wi-Fi panel on Android 10+ |
| **Location Settings & GPS Check** | No (100% offline) | Uses Android `Settings` & `LocationManager` |
| **Open Installed Apps** | No (100% offline) | Uses local `PackageManager` (`<queries>`) |
| **Call by Contact Name / Number** | No (100% offline) | Uses local Contacts + cellular carrier network |
| **Voice Recognition (Speech-to-Text)** | Usually Yes* | Offline if Google's offline voice pack is downloaded on device |
| **AI Chat, File Analysis, Live Screen & Cloud Sync** | Yes | Cloud inference (Firebase AI Logic / Custom LLM) & Firestore |

---

## Memory (RAM) Footprint & 32-Bit Optimization

Prometheus AI runs **zero on-device LLM weights or 64-bit native `.so` libraries**, keeping memory consumption low even on 4 GB RAM devices:

| Usage Mode | Typical RAM Usage (PSS) | Why It Stays Low |
|---|---|---|
| **Idle / Background (no live service)** | **~45 – 75 MB** | Standard Kotlin/Compose process without heavy local ML runtimes |
| **Active Chat Workspace** | **~90 – 145 MB** | Cloud inference + paged Firestore history; photos downscaled to max `1024px` |
| **Home-Button Assist Pop-Up** | **~80 – 120 MB** | Single translucent Compose sheet over active app |
| **Live Floating Orb + 480p Screen Capture** | **~130 – 195 MB** | Native `WindowManager` views (no second Compose tree), 2-buffer `ImageReader` scaled to `540px` max edge (~1.5 MB/frame), immediate `Bitmap.recycle()` after each frame |
| **Peak (720p Capture or Large Image/PDF Analysis)** | **~180 – 250 MB** | Temporary decode buffer reclaimed right after upload/display |

> *Note: Exact RSS/PSS varies slightly by Android OS version, OEM skin (Samsung One UI / Experience), and screen DPI. You can view your device's live available memory inside the app's **Device Setup** tab or Android's **Developer Options → Running Services / Memory**.*

---

## Tech Stack

- **Language & UI:** Kotlin, Jetpack Compose, Material Design 3
- **AI & Networking:** Firebase AI Logic (`firebase-ai`), OkHttp (OpenAI-compatible custom LLM streaming)
- **Auth & Persistence:** Firebase Auth + Jetpack `CredentialManager` (Google Sign-In), Cloud Firestore, DataStore Preferences
- **Android System APIs:** `MediaProjection`, `ImageReader`, `WindowManager` Overlay, `VoiceInteractionService`, `SpeechRecognizer`, `TextToSpeech`, `CameraManager`, `WifiManager`, `LocationManager`, `ContactsContract`
- **Image Loading:** Coil Compose
- **SDK Targets:** `minSdk = 24` (Android 7.0) · `targetSdk = 36` (Android 16)

---

## Project Structure

```text
app/src/main/java/com/example/
├── MainActivity.kt                          # Main app shell & tab navigation
├── ai/
│   ├── GeminiAiRepository.kt                # Firebase AI Logic chat, vision, narration & image gen
│   ├── CustomLlmClient.kt                   # OpenAI-compatible private provider client (e.g. OmniRoute)
│   └── CustomLlmImageExtractor.kt           # Image extraction helper for custom LLM responses
├── data/
│   ├── model/                               # ChatModels, CustomLlmProvider
│   └── repository/                          # FirestoreChatRepository, PreferencesRepository, CustomProviderStore
├── engine/
│   ├── DeviceActionEngine.kt                # Offline calls, app launcher, flashlight, Wi-Fi & location
│   ├── HandsFreeVoiceEngine.kt              # SpeechRecognizer + TextToSpeech loop
│   ├── ScreenCaptureEngine.kt               # Scaled 480p/720p MediaProjection frame sampler
│   ├── LiveSessionController.kt             # Shared live state flow between UI & foreground service
│   ├── FileAttachmentHelper.kt              # Zero-permission document/file reader
│   └── ImageMediaHelper.kt                  # Memory-safe bitmap scaling & SAF/MediaStore saving
├── firebase/
│   └── AppCheckConfig.kt                    # Firebase App Check setup
├── service/
│   ├── FloatingLiveService.kt               # Foreground service for screen capture & floating orb HUD
│   ├── PrometheusVoiceInteractionService.kt # Default Digital Assistant registration
│   └── PrometheusRecognitionService.kt      # System speech recognition service entry
└── ui/
    ├── AuthScreen.kt                        # Google Sign-In flow
    ├── ChatWorkspaceScreen.kt               # Chat feed, file/photo upload, image studio & model menu
    ├── LiveCompanionScreen.kt               # Live screen companion controls & transcript
    ├── AssistOverlayActivity.kt             # Translucent Home-button long-press pop-up
    ├── DeviceSetupScreen.kt                 # Diagnostics, permissions, quality & voice tuning
    ├── ModelSelectorSheet.kt                # Built-in & private provider switcher
    ├── AddPrivateProviderDialog.kt          # Add/edit custom OpenAI-compatible endpoints
    └── theme/                               # Material 3 theme, colors & typography
```

---

## Permissions & Privacy

Prometheus AI follows least-privilege Android permissions:
- **Zero-permission pickers:** Uses Android Photo Picker / Storage Access Framework (`OpenDocument`, `CreateDocument`) instead of broad storage permissions.
- **Play-compliant app discovery:** Uses `<queries>` for launcher apps instead of `QUERY_ALL_PACKAGES`.
- **Optional runtime permissions:** Contacts (`READ_CONTACTS`), Direct Calling (`CALL_PHONE`), and Coarse Location (`ACCESS_COARSE_LOCATION`) are only requested when you use those commands or enable them in **Device Setup**.

---

## Building Locally

1. **Prerequisites:** Android Studio (Ladybug or newer) with JDK 11 and Android SDK 36.
2. **Firebase Configuration:** Add your own `app/google-services.json` from the Firebase Console (enable **Firebase Authentication → Google**, **Cloud Firestore**, **Firebase AI Logic**, and **App Check**).
3. **Build Debug APK:**
   ```bash
   ./gradlew :app:assembleDebug
   ```
4. **Run Unit / Robolectric Tests:**
   ```bash
   ./gradlew :app:testDebugUnitTest
   ```
5. **Security Note:** Never commit personal API keys or private provider tokens to Git. Private LLM provider credentials entered inside the app are stored locally on-device.
