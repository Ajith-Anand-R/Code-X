# Local Network Setup & Testing Matrix

CodeX and Ctrl are engineered for **100% offline local Wi-Fi / LAN / hotspot operation** with zero internet connectivity and zero cloud dependencies.

---

## 1. Offline LAN / Wi-Fi Setup & Ports

1. Connect both the **CodeX (Admin)** and **Ctrl (Client)** devices to the same Wi-Fi router, local Ethernet-bridged AP, or a phone's offline Wi-Fi hotspot (no internet uplink required).
2. Ensure **AP / Client Isolation** is **disabled** on the Wi-Fi router so devices on the subnet can reach each other directly via peer-to-peer LAN IPv4.
3. Ensure multicast traffic is permitted on the Wi-Fi network if relying on automatic mDNS/NSD discovery when DHCP changes CodeX's IP.

### Ports & Discovery

| Protocol / Component | Port / Service | Notes |
| :--- | :--- | :--- |
| **WSS Signaling (`CodeXWebSocketServer`)** | `8443/TCP` (ephemeral fallback `0` if `8443` is busy) | Encrypted TLS WebSocket (`DefaultSSLWebSocketServerFactory`); Ctrl pins the exact SHA-256 leaf cert fingerprint. |
| **NSD / mDNS (`NsdAdvertiser` & `NsdAdminDiscoverer`)** | `5353/UDP` (mDNS), service type `_codex-ctrl._tcp.` | Advertises TXT attributes `adminId` and `port`. Ctrl acquires `WifiManager.MulticastLock("ctrl_nsd_lock")` only while discovering/reconnecting and **stops NSD immediately upon `AuthOk`**. |
| **WebRTC Media (`WebRtcSenderClient` & `WebRtcReceiverClient`)** | Ephemeral `UDP` host ports | `iceServers` is an empty list (`emptyList()`) on both sides — strictly LAN host ICE candidates, no STUN/TURN. |

---

## 2. Walkthrough: 4-Digit PIN Setup & QR / Easy Pairing

### Step A — CodeX First Launch & 4-Digit PIN
1. Launch **CodeX** on the Admin device.
2. On first launch, CodeX displays **"Set 4-Digit Admin PIN"** with a custom numeric keypad and 4-dot indicator (`AuthStep.SETUP_CREATE`).
3. Enter a 4-digit PIN, then confirm it (`AuthStep.SETUP_CONFIRM`). The PIN is salted (`16` random bytes) and hashed with `PBKDF2WithHmacSHA256` (`120,000` iterations) via `PinHasher` and saved in Room (`AdminAuthDao`).
4. Subsequent launches show the **Unlock** keypad (`AuthStep.UNLOCK`). Five wrong PIN attempts trigger a **30-second cooldown timer**. You can change the PIN or lock the app from the Dashboard top bar.

### Step B — Start Local WSS Server & Generate Pairing QR
1. On the CodeX **Dashboard**, verify the Server Status card shows **Running**, your LAN IP:port (e.g., `192.168.1.25:8443`), and **WSS TLS Active**. (It auto-starts once on first Dashboard entry; you can toggle it anytime.)
2. Tap **Pair Device** (or **Manage Devices → Pair New Device**) to open `QrPairingDialog`.
3. CodeX generates a one-time `pairingToken` (valid for **5 minutes**, with live countdown and Refresh button) and encodes `QrPairingPayload` (`adminId`, `adminName`, `host`, `port`, `serviceName`, `certFingerprint`, `pairingToken`, `expiresAtEpochMs`) into:
   - A ZXing QR code (`QrBitmapGenerator`)
   - A copyable short pairing code string (`CODEX:<base64url>`) for camera-less or cross-device easy paste.

### Step C — Pair Ctrl Client
1. Launch **Ctrl** on the client device (`RegistrationScreen`). Note its unique persistent `deviceId` and device name.
2. Choose either:
   - **Scan QR Code**: Grant `CAMERA` permission when prompted; CameraX + offline ZXing `QRCodeReader` (`QrScannerAnalyzer`) scans CodeX's QR code.
   - **Enter / Paste Pairing Code**: Paste the `CODEX:<base64url>` string (or raw JSON / `codex://` URI) into `PastePairingCodeDialog`.
3. Ctrl opens a pinned WSS connection to `wss://<host>:<port>`, sends `PairRequest`, receives `PairAccepted(adminId, adminName, deviceSecret)`, encrypts `deviceSecret` with Android Keystore `AES-256-GCM`, saves `AdminPairingEntity` in Room, and transitions to `CtrlDashboardScreen`.
4. Ctrl immediately opens an authenticated WSS session (`AuthChallenge` → `AuthResponse(HMAC-SHA256)` → `AuthOk`) and shows **Connected**.

### Step D — Persistent Screen Sharing & Zero-Reconsent Reconnect
1. On Ctrl's Dashboard, tap **Start Screen Sharing** and approve the OS MediaProjection dialog **once**.
2. Ctrl starts `MediaProjectionForegroundService` (`foregroundServiceType="mediaProjection"`), creates a single parked `VirtualDisplay` with `surface = null`, sends `SessionReady(w, h)` to CodeX, and stays in `ReadyPaused` (**zero frames captured, zero WebRTC encoding, zero video network traffic**).
3. On CodeX's Dashboard, the device displays the **Screen Ready** badge. Tap **Mirror Screen** to open `ScreenViewerScreen`.
4. CodeX sends `StartStream` → Ctrl attaches a WebRTC `Surface` to the existing `VirtualDisplay` and streams crisp `1080p` hardware-encoded video (`MAINTAIN_RESOLUTION`).
5. Tap **Disconnect** (or Back) on CodeX → CodeX sends `StopStream` → Ctrl disposes `PeerConnection`, `VideoSource`, `SurfaceTextureHelper`, and `EglBase`, and calls `virtualDisplay.setSurface(null)`.
6. Tap **Mirror Screen** again on CodeX → streaming resumes **with zero additional OS consent prompts** on Ctrl!
7. Tap **Stop Sharing** on Ctrl (in-app or via the persistent notification action) to send `SessionStopped`, release `VirtualDisplay` + `MediaProjection`, and stop `MediaProjectionForegroundService`.

---

## 3. Multi-Device Test Matrix (Android 10–17 / API 29–36)

| Scenario | Android 10–12 (API 29–32) | Android 13 (API 33) | Android 14 (API 34) | Android 15–17 (API 35–36) |
| :--- | :--- | :--- | :--- | :--- |
| **PIN Setup, Unlock & 5-Fail Lockout** | Required pass | Required pass | Required pass | Required pass |
| **Runtime `POST_NOTIFICATIONS`** | Not needed (`< 33`) | Prompted on launch / dashboard | Prompted on launch / dashboard | Prompted on launch / dashboard |
| **Offline ZXing QR & Easy Code Pairing** | Required pass | Required pass | Required pass | Required pass |
| **Single-Use MediaProjection Consent** | `startForeground` + `getMediaProjection` once | Same | `startForeground` with `FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION` **before** `getMediaProjection`; `Callback` registered before `createVirtualDisplay` | Same + full-screen/partial capture compatibility |
| **Zero-Reconsent Pause/Resume (`setSurface(null)`)** | Repeated `Mirror Screen` works without re-prompt | Same | Repeated `Mirror Screen` works without re-prompt | Repeated `Mirror Screen` works without re-prompt |
| **System Status Chip / Screen Lock Stop** | Notification Stop Sharing cleans up | Notification Stop Sharing cleans up | `MediaProjection.Callback.onStop()` cleans up & sends `SessionStopped` | Status-bar Cast chip Stop triggers `onStop()` cleanly |
| **DHCP IP Change / NSD Reconnect** | Exponential backoff `2s..30s` + NSD `_codex-ctrl._tcp.` resolves new IP; NSD stops on `AuthOk` | Same | Same | Same |
| **Crisp Text (`MAINTAIN_RESOLUTION`) & Quality Pill** | 1080p readable UI text; `GOOD`/`FAIR`/`POOR` pill updates every 2s | Same | Same | Same |
