# CodeX & Ctrl — Offline LAN Screen-Sharing Suite

**CodeX** (Admin Viewer) and **Ctrl** (Controlled Client) provide low-latency, hardware-accelerated screen mirroring over local Wi-Fi / LAN for Android 10–17 (`API 29–36`), with zero internet, Firebase, or cloud dependencies.

---

## Key Features

- **100% Offline Local Networking**: Encrypted WSS signaling (`Java-WebSocket` / `OkHttp`) + automatic NSD/mDNS (`_codex-ctrl._tcp.`) discovery + direct LAN WebRTC (`emptyList()` ICE servers).
- **Strong Local Security**:
  - **CodeX 4-Digit PIN Lock**: Salted `PBKDF2WithHmacSHA256` (`120,000` iterations) + constant-time verification + 5-attempt / 30s lockout.
  - **QR & Easy Code Pairing**: Offline ZXing QR generation & CameraX/ZXing scanning (`CODEX:<base64url>` easy-paste support), 5-minute single-use pairing tokens.
  - **TLS Pinning & HMAC Auth**: 2048-bit RSA self-signed X.509 cert pinned by exact SHA-256 fingerprint (`PinnedTlsSocketFactory`), Android Keystore AES-256-GCM secret storage, and HMAC-SHA256 challenge-response authentication.
- **Zero-Reconsent MediaProjection Persistence**: Ctrl approves MediaProjection once and parks the `VirtualDisplay` with `surface = null` (`ReadyPaused`) when idle — zero frames, zero encoding, and instant reconnects when CodeX opens `Mirror Screen`.
- **Sharp UI & Text Clarity**: Hardware WebRTC encoding (`isScreencast = true`, `DegradationPreference.MAINTAIN_RESOLUTION`, up to `1080p`, `15–24 fps`, `1.5–3.5 Mbps`) with 2s quality telemetry (`GOOD` / `FAIR` / `POOR`).

---

## Packaged Debug APKs

- [`dist/CodeX.apk`](dist/CodeX.apk) — CodeX Admin Viewer (`com.codex.admin`)
- [`dist/Ctrl.apk`](dist/Ctrl.apk) — Ctrl Screen-Sharing Client (`com.ctrl.client`)

---

## Documentation

- [Architecture & Security Design](docs/ARCHITECTURE.md) — Module map, Clean Architecture + MVVM, WSS/JSON signaling protocol, TLS pinning + HMAC auth, Android 10–17 MediaProjection persistence, and WebRTC text optimization.
- [Build & Install Guide](docs/BUILD_AND_INSTALL.md) — CLI (`gradlew`) and Android Studio build instructions, unit test commands, and `adb install` walkthrough.
- [Network Setup & Testing Matrix](docs/NETWORK_AND_TESTING.md) — Offline Wi-Fi/LAN configuration, NSD/mDNS & WebRTC ports, 4-digit PIN + QR pairing walkthrough, and Android 10–17 test matrix.
