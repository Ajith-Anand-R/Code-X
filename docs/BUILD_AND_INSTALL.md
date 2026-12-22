# Build and Install Guide

This guide covers building **CodeX** (Admin Viewer) and **Ctrl** (Controlled Client) from the command line or Android Studio, running unit tests, and installing the debug APKs onto Android 10–17 (`API 29–36`) devices.

---

## 1. Prerequisites

- **JDK**: Java 21 (configured in Gradle; Java source/target compatibility is `VERSION_17`)
- **Android SDK**:
  - `compileSdk = 36` (Android 16)
  - `targetSdk = 36`
  - `minSdk = 29` (Android 10)
  - Android Gradle Plugin `9.0.1`, Kotlin `2.3.20`, KSP `2.3.6`, Gradle `9.3.1`
- **Devices**: Two Android devices (or emulators with Wi-Fi / LAN access for local network testing) running Android 10–17.
- **Offline Ready**: All dependencies are standard Maven Central / Google Maven libraries. Once synced/cached by Gradle, both apps operate 100% offline with zero cloud accounts or `google-services.json`.

Ensure `local.properties` exists in both `CodeX/` and `Ctrl/` pointing to your Android SDK (e.g., `sdk.dir=C\:\\Users\\<user>\\AppData\\Local\\Android\\Sdk` on Windows or `sdk.dir=/Users/<user>/Library/Android/sdk` on macOS).

---

## 2. Building from the Command Line (CLI)

> **Important:** `CodeX/` and `Ctrl/` are independent multi-module Gradle projects. Run Gradle inside each project directory.

### Windows (PowerShell)

```powershell
# Build and test CodeX (Admin)
cd c:\Users\ajith\Desktop\CodeX\CodeX
.\gradlew.bat testDebugUnitTest assembleDebug

# Build and test Ctrl (Client)
cd c:\Users\ajith\Desktop\CodeX\Ctrl
.\gradlew.bat testDebugUnitTest assembleDebug
```

### macOS / Linux

```bash
# Build and test CodeX (Admin)
cd CodeX
./gradlew testDebugUnitTest assembleDebug

# Build and test Ctrl (Client)
cd ../Ctrl
./gradlew testDebugUnitTest assembleDebug
```

### Generated APK Outputs

- **CodeX Debug APK**: `CodeX/app/build/outputs/apk/debug/app-debug.apk`
- **Ctrl Debug APK**: `Ctrl/app/build/outputs/apk/debug/app-debug.apk`
- **Packaged Distribution APKs**:
  - `dist/CodeX.apk`
  - `dist/Ctrl.apk`

---

## 3. Building in Android Studio

1. Open **Android Studio** (Ladybug / Meerkat or newer supporting AGP `9.0.1` and SDK 36).
2. Open `CodeX/` as one project (or open `Ctrl/` in a second Android Studio window).
3. Wait for Gradle Sync to finish.
4. Select build variant `debug` (`app` run configuration).
5. Click **Run** (`Shift+F10`) to deploy directly to a connected device, or **Build > Build APK(s)** to generate `app-debug.apk`.

---

## 4. Installing via `adb` (Side-Loading Prebuilt APKs)

Enable **Developer Options** and **USB Debugging** on both Android devices, then connect via USB (or wireless ADB):

```powershell
# List connected devices
adb devices

# Install CodeX on the Admin device
adb -s <ADMIN_DEVICE_SERIAL> install -r dist\CodeX.apk

# Install Ctrl on the Client device
adb -s <CLIENT_DEVICE_SERIAL> install -r dist\Ctrl.apk
```

If upgrading from a different signing key, uninstall first:

```powershell
adb -s <ADMIN_DEVICE_SERIAL> uninstall com.codex.admin
adb -s <CLIENT_DEVICE_SERIAL> uninstall com.ctrl.client
```

---

## 5. Required Runtime Permissions

| App | Permission | Purpose & Prompt Timing |
| :--- | :--- | :--- |
| **CodeX** | `POST_NOTIFICATIONS` (API 33+) | Shows foreground signaling server notification (`SignalingServerService`). Prompted on launch. |
| **Ctrl** | `CAMERA` | Requested only when opening the offline ZXing QR scanner (optional if pasting pairing code). |
| **Ctrl** | `POST_NOTIFICATIONS` (API 33+) | Displays persistent `"Ctrl Screen Sharing Active"` notification with **Stop Sharing** action. |
| **Ctrl** | OS MediaProjection Consent | Requested once per sharing session via `MediaProjectionManager.createScreenCaptureIntent()` when user taps **Start Screen Sharing**. |
