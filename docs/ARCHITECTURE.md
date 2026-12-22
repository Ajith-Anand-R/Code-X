# CodeX & Ctrl Architecture

CodeX (Admin Viewer) and Ctrl (Controlled Screen-Sharing Client) are two offline-first Android applications (Android 10–17, `minSdk = 29`, `targetSdk = 36`, `compileSdk = 36`) built with **Clean Architecture + MVVM**, **Jetpack Compose**, **Hilt**, **Room**, **Kotlin Coroutines / StateFlow**, **Java-WebSocket / OkHttp WSS**, and **WebRTC (`io.github.webrtc-sdk:android`)**.

Zero internet, Firebase, Google Play Services, or STUN/TURN servers are used. All discovery, pairing, signaling, and video streaming remain strictly on the local Wi-Fi/LAN.

---

## 1. Module Map

Both apps follow a strict `app` → `feature/*` → `core/*` dependency graph.

### CodeX (Admin Viewer — `com.codex.admin`)

| Module | Layer / Responsibility |
| :--- | :--- |
| `:app` | Application entry (`CodeXApplication`, `MainActivity`), `CodeXTheme`, `CodeXNavHost` (`auth` → `dashboard` → `device_management` → `screen_viewer/{deviceId}`), runtime `POST_NOTIFICATIONS` permission on API 33+. |
| `:core:model` | Domain models (`PairedDevice`, `QrPairingPayload`, `StreamQualityMetrics`, `QualityTier`, `ActiveSession`, `ServerStatus`, `StreamConfig`) and sealed `@Serializable SignalingMessage` hierarchy (`SignalingJson`). |
| `:core:security` | `PinHasher` (PBKDF2WithHmacSHA256), `CryptoManager` / `KeystoreCryptoManager` (AES-256-GCM), `LocalTlsCertificateManager` (BouncyCastle 2048-bit RSA self-signed X.509 + PKCS12), `HmacAuthHelper` (HMAC-SHA256 + `SecureRandom`), `SecurityModule`. |
| `:core:database` | Room `CodeXDatabase` (`version = 1`), `AdminCredentialEntity`, `PairedDeviceEntity`, `SessionLogEntity`, DAOs (`AdminAuthDao`, `PairedDeviceDao`, `SessionLogDao`), `DatabaseModule`. |
| `:feature:authentication` | 4-digit PIN setup, unlock, change PIN, and 5-attempt / 30s lockout (`AuthRepositoryImpl`, `SetupAdminPinUseCase`, `VerifyAdminPinUseCase`, `AuthViewModel`, `AuthScreen`, `NumericKeypad`, `PinDotsIndicator`). |
| `:feature:local_server` | `CodeXWebSocketServer` (WSS on `8443` with ephemeral fallback), `SignalingProtocolHandler`, `NsdAdvertiser` (`_codex-ctrl._tcp.`), `LocalNetworkAddressProvider`, `SignalingServerService` (`foregroundServiceType="dataSync"`), `LocalServerController`. |
| `:feature:device_management` | `CreateQrPairingSessionUseCase`, `RemoveDeviceUseCase`, `PairingPayloadCodec` (`JSON` + `CODEX:<base64url>`), `QrBitmapGenerator` (ZXing), `QrPairingDialog`, `DeviceManagementViewModel`, `DeviceManagementScreen`. |
| `:feature:dashboard` | `DashboardRepositoryImpl`, `DashboardViewModel`, `DashboardScreen` (server status toggle, LAN IP:port, active sessions, paired device list with `Screen Ready` / `Viewing` / `Mirror Screen`). |
| `:feature:webrtc_receiver` | `WebRtcReceiverClient` (hardware decoder + `FallbackVideoDecoderFactory`, empty `iceServers`, 2s `getStats` telemetry), `StreamQualityCalculator`, `ScreenViewerViewModel`, `ScreenViewerScreen` (fullscreen `SurfaceViewRenderer` + quality HUD). |

### Ctrl (Controlled Client — `com.ctrl.client`)

| Module | Layer / Responsibility |
| :--- | :--- |
| `:app` | Application entry (`CtrlApplication`, `MainActivity`), `CtrlDarkTheme`, `CtrlNavHost` (`registration` ↔ `dashboard`), `ActivityResultLauncher` for `MediaProjectionManager.createScreenCaptureIntent()`, runtime `CAMERA` & `POST_NOTIFICATIONS`. |
| `:core:model` | Domain models (`QrPairingPayload`, `PairedAdminInfo`, `ClientConnectionState`, `CaptureSessionState`, `StreamConfig`) and identical `@Serializable SignalingMessage` hierarchy (`SignalingJson`). |
| `:core:security` | `KeystoreCryptoManager` (AndroidKeyStore AES-256-GCM), `PinnedTlsSocketFactory` (pins CodeX's exact leaf cert SHA-256 fingerprint), `HmacSigner`, `SecurityModule`. |
| `:core:database` | Room `CtrlDatabase` (`version = 1`), `LocalDeviceEntity`, `AdminPairingEntity`, `RegistrationDao`, `DatabaseModule`. |
| `:feature:local_connection` | `NsdAdminDiscoverer` (discovers `_codex-ctrl._tcp.` with `MulticastLock`, stops immediately on `AuthOk`), `CtrlWebSocketClient` (OkHttp pinned WSS, `30s` WebSocket ping, exponential backoff `2s..30s`). |
| `:feature:device_registration` | `QrPayloadParser` (`JSON`, `CODEX:<base64url>`, `codex://` / `ctrl://` URIs), `RoomRegistrationRepository`, `PairWithAdminUseCase`, `QrScannerAnalyzer` (CameraX + offline ZXing `QRCodeReader`), `PastePairingCodeDialog`, `RegistrationViewModel`, `RegistrationScreen`. |
| `:feature:screen_capture` | `MediaProjectionForegroundService` (`foregroundServiceType="mediaProjection"`), `PersistentVirtualDisplayManager`, `CaptureStateMachine`, `ScreenMetricsProvider`. |
| `:feature:webrtc_sender` | `PersistentVirtualDisplayCapturer`, `WebRtcSenderClient` (`HardwareVideoEncoderFactory`, `isScreencast = true`, `DegradationPreference.MAINTAIN_RESOLUTION`), `AdaptiveBitrateController`, `ResolutionScaler`. |
| `:feature:session_management` | `SessionCoordinator` (single source-of-truth `StateFlow` coordinating connection, capture service, and WebRTC sender), `MediaProjectionServiceController`, `CtrlDashboardViewModel`, `CtrlDashboardScreen`. |

---

## 2. Clean Architecture + MVVM Data Flow

- **Domain Layer**: Pure Kotlin use cases, repository interfaces, state machines (`SignalingProtocolHandler`, `CaptureStateMachine`, `AdaptiveBitrateController`, `StreamQualityCalculator`, `QrPayloadParser`), and immutable models in `:core:model`.
- **Data Layer**: Room DAOs, Keystore/TLS crypto wrappers, NSD advertisers/discoverers, WSS servers/clients, and WebRTC peer-connection wrappers.
- **UI / Presentation Layer**: Jetpack Compose screens observing `StateFlow` exposed by `@HiltViewModel` ViewModels via `collectAsStateWithLifecycle()`. One-off navigation/feedback events travel over buffered `SharedFlow`.

---

## 3. Signaling Protocol (WSS + JSON)

All control signaling uses `kotlinx.serialization.json.Json` with `classDiscriminator = "type"`, `ignoreUnknownKeys = true`, `encodeDefaults = true`, and explicit `@SerialName` matching each message class name across both apps:

```
Ctrl (Client)                                     CodeX (Admin Server)
     |                                                     |
     |--- WSS Connect (TLS pinned to QR certFingerprint) ->|
     |                                                     |
     |  [First-Time Pairing]                               |
     |--- PairRequest(deviceId, name, model, token) ------>| (Verify 1-time 5-min token)
     |<-- PairAccepted(adminId, adminName, deviceSecret) --| (or PairRejected)
     |                                                     |
     |  [Authenticated Session]                            |
     |<-- AuthChallenge(nonce) ----------------------------|
     |--- AuthResponse(deviceId, name, hmacHex) ---------->| (Verify HMAC(secret, "$nonce:$deviceId"))
     |<-- AuthOk(adminId) ---------------------------------| (Ctrl stops NSD immediately)
     |                                                     |
     |  [User Grants MediaProjection Once]                 |
     |--- SessionReady(screenWidth, screenHeight) -------->| (Zero encoding while paused)
     |                                                     |
     |  [Admin Opens ScreenViewer]                         |
     |<-- StartStream(maxW, maxH, targetFps, maxKbps) -----|
     |--- SdpOffer(sdp) ---------------------------------->|
     |<-- SdpAnswer(sdp) ----------------------------------|
     |<-- IceCandidateMsg(...) / Sdp ICE ----------------->|
     |========== Direct LAN WebRTC Video Stream ==========>|
     |<-- QualityFeedback(rttMs, packetLossPercent) -------| (Every 2s while viewing)
     |                                                     |
     |  [Admin Closes Viewer]                              |
     |<-- StopStream(reason) ------------------------------| (Ctrl disposes WebRTC, parks VirtualDisplay)
     |                                                     |
     |  [User Stops Sharing / Admin Unpairs]               |
     |--- SessionStopped(reason) ------------------------->|
     |<-- DeviceUnpaired(reason) --------------------------|
```

---

## 4. Security Architecture

1. **Admin PIN Authentication (CodeX)**:
   - 4-digit PIN hashed with `PBKDF2WithHmacSHA256` (`120,000` iterations, `16`-byte `SecureRandom` salt) in `PinHasher` and verified in constant time via `MessageDigest.isEqual`.
   - 5 consecutive failed attempts trigger a 30-second cooldown lockout persisted across restarts.
2. **Offline Local TLS + Certificate Pinning**:
   - `LocalTlsCertificateManager` generates a 2048-bit RSA self-signed X.509 certificate (`SHA256WithRSA`, `10`-year validity) stored in a password-protected PKCS12 keystore (`codex_server.p12`), with the keystore password encrypted via Android Keystore (`AES-256-GCM`).
   - The certificate's 64-character lowercase SHA-256 fingerprint is embedded in `QrPairingPayload`.
   - Ctrl's `PinnedTlsSocketFactory` validates both the `X509TrustManager` chain and `HostnameVerifier` against that exact pinned SHA-256 digest using `MessageDigest.isEqual`.
3. **Per-Device Secret + Challenge-Response Auth**:
   - On valid `PairRequest`, CodeX generates a 32-byte `SecureRandom` `deviceSecret`, stores it encrypted in `PairedDeviceDao`, and delivers it over pinned WSS in `PairAccepted`.
   - Ctrl encrypts `deviceSecret` with Android Keystore `AES-256-GCM` before persisting `AdminPairingEntity`.
   - Every reconnect authenticates with `HMAC-SHA256(deviceSecret, "$nonce:$deviceId")` verified in constant time.

---

## 5. Android 10–17 MediaProjection Persistence

To support Android 10–17 (`API 29–36`) without re-prompting the user whenever the admin starts or stops viewing:

1. **Foreground Service**: `MediaProjectionForegroundService` declares `android:foregroundServiceType="mediaProjection"` and calls `ServiceCompat.startForeground(...)` **before** calling `MediaProjectionManager.getMediaProjection(resultCode, resultData)` (required on Android 14+).
2. **Single-Use Consent Token**: `resultCode` and `resultData` are consumed once and cleared (`intent.removeExtra(EXTRA_RESULT_DATA)`), never cached or reused.
3. **Callback Before VirtualDisplay**: `PersistentVirtualDisplayManager` registers `MediaProjection.Callback` (`onStop`, `onCapturedContentResize`) before calling `projection.createVirtualDisplay(..., surface = null, ...)` (required on Android 14+).
4. **Zero-Overhead Pause & Reconnect**:
   - Initially and on `StopStream` or WebSocket disconnect, `PersistentVirtualDisplayCapturer.stopCapture()` calls `virtualDisplayManager.detachSurface()` (`virtualDisplay.setSurface(null)`), stops `SurfaceTextureHelper`, and disposes the `PeerConnection`, `VideoTrack`, `VideoSource`, `PeerConnectionFactory`, and `EglBase`.
   - The `MediaProjection` and `VirtualDisplay` remain alive in `ReadyPaused` with zero frame delivery and zero CPU/GPU encoding overhead.
   - When the admin sends `StartStream` again, `WebRtcSenderClient` creates a fresh capture `Surface` and calls `virtualDisplayManager.attachSurface(surface, w, h, dpi)` without triggering another OS consent dialog.
5. **Clean Teardown**: Tapping "Stop Sharing" (in-app or notification action) or receiving `MediaProjection.Callback.onStop()` (e.g., Android 15+ system status chip stop) releases the `VirtualDisplay`, stops the `MediaProjection`, notifies CodeX (`SessionStopped`), and stops the foreground service.

---

## 6. WebRTC Optimization for Sharp Text & Zero Idle Overhead

- **LAN-Only ICE**: Both `WebRtcSenderClient` and `WebRtcReceiverClient` pass `emptyList()` for `iceServers`, gathering local LAN host candidates immediately without internet STUN/TURN probes.
- **Hardware Encoding & Decoding**:
  - Ctrl uses `HardwareVideoEncoderFactory(eglBaseContext, enableIntelVp8Encoder = true, enableH264HighProfile = true)` and `VideoSource(isScreencast = true)`.
  - CodeX uses `FallbackVideoDecoderFactory` (hardware decoder with automatic software fallback) and renders via `SurfaceViewRenderer` (`SCALE_ASPECT_FIT` + hardware scaler).
- **Crisp Text Priority**: `AdaptiveBitrateController` sets `RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION` (`scaleResolutionDownBy = 1.0`), capping capture up to `1080p` (`1920px` max edge preserving aspect ratio via `ResolutionScaler`), `15–24 fps`, and `1.5–3.5 Mbps`. Moderate congestion reduces FPS/bitrate first so UI text stays razor-sharp; resolution scaling (`1.25x`, `BALANCED`) only engages after 3 consecutive severe congestion samples (`loss >= 8%` or `rtt >= 300ms`) and snaps back to `MAINTAIN_RESOLUTION` on recovery.
- **Zero Idle Polling**: WSS uses a 30s OkHttp WebSocket ping interval; NSD discovery stops immediately upon `AuthOk`; `getStats` runs only during an active stream; parked `ReadyPaused` sessions produce zero frames and zero WebRTC traffic.
