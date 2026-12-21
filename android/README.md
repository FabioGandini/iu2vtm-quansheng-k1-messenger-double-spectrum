# K10 BLE Plus (Android Companion App)

Companion Android application for **UV-K10 Pro Custom Firmware** (`F4HWN K10`), designed with full protocol and UI parity to **K10 BLE Plus (iOS)**.

## Features

- **5-Tab Interface**: `Map` (APRS), `Satellites`, `Radio`, `Channels`, `Settings`
- **BLE UART (`0xFF12` / `FFF2` / `FFF3`)**: Auto-reconnect, fast-reconnect, MTU negotiation, strictly ignores PhyPlus OTA service (`5833FF01`)
- **Dual-VFO Live Radio Screen**: VFO A/B status, VFO/MR badge, channel name, power/modulation/bandwidth tags, battery voltage & percentage, S-meter RSSI, real-time RAM `0x07D0` tuning (zero Flash wear)
- **BLE Receive Audio & Recording**: `0x07E0` / `0x07E6` IMA-ADPCM decoding (8 kHz), low-latency `AudioTrack` monitoring, automatic squelch-gated WAV recording with built-in playback/seek/share, and **Bluetooth Module Boost (`0x07E4`)** volatile 15 ms connection-interval hook
- **APRS & TNC**: OpenStreetMap (`osmdroid`, no API key required), AX.25 RF RX/TX (`0x02E1`/`0x02DD`), APRS-IS (`:14580`) with auto-passcode & RX-iGate forwarding, Monitor & Messages tabs
- **Satellite Tracker**: Built-in 16-transponder amateur satellite catalog, CelesTrak TLE fetch/cache, pass prediction, Polar Skyplot, and live 1 Hz RAM Doppler tuning
- **1,024-Channel Manager**: Read/Write PY25Q16 Flash (`0x0C0000`/`0x0C4000`/`0x0C8000`) with hot reload (`0x07D2`), search, editor, and CSV export
- **Settings & Calibration Backup**: Full F4HWN K10 settings (`0x0CA000`) read/write, Factory Calibration (`0x020000`) SHA-256 backup & export, Firmware Install Guide, and 6 languages (`en`, `zh-rCN`, `zh-rTW`, `ja`, `es`, `fr`)

## Build

### Android Studio
1. Open `android/` in Android Studio (Ladybug 2024.2+ with JDK 17).
2. Let Gradle sync and run **Build → Build APK(s)**.

### GitHub Actions (CI & Release)
- **PR / Branch CI**: Pushing changes under `android/` runs `.github/workflows/android.yml` and uploads `K10BlePlus-Android-Debug-APK` as a build artifact.
- **GitHub Release**: Pushing a firmware tag `v<K10_BLE_VERSION>` runs `.github/workflows/release.yml`, which builds `k10bleplus-android.v<version>.apk` and attaches it directly to the GitHub Release alongside the firmware `.bin`, K10 `.app` zip, and `manifest.json`. You can also manually trigger `Release` (`workflow_dispatch`) on an existing tag with `build_android: true` to attach or update the APK.
- **Optional Release Signing**: If you want a persistent signing certificate across updates, add repository secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD`. Without them, `assembleRelease` automatically falls back to the debug signing config so the released APK remains directly installable.
