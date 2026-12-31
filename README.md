# iJoyDash

A custom Android dashboard / head-unit overlay for the **Evolute i-Joy** (Yato1 / AC8257, Android 9)
electric-vehicle head unit. It replaces the stock media / phone / climate UI with a single coherent
dark dashboard, while keeping all vehicle functions on the **stock firmware mechanisms** (no firmware
flashing, no root required beyond the platform signature the device already trusts).

> Current version: **v46_18**. Companion: **iJoyCompanion v0.38**.

## Features

- **Главная (Main)** — live speed, energy-flow (traction / regen / idle), climate readout, trip stats,
  speed chart with flow-colored segments, phone notifications, navigation turn prompts.
- **Медиа (Media)** — unified control over Bluetooth / Radio / USB on the stock sources; now-playing with
  cover art, transport, like & play queue (Yandex Music via the companion), radio scan / presets.
- **Телефон (Phone)** — contacts (PBAP), recent calls (CallLog), dialpad, contact photos; replaces the stock
  dialer using stock HFP / PBAP / telecom `InCallService` (opt-in). Steering-wheel call keys supported.
- **Авто (Car)** — body schematic (doors / windows / trunk / steering), climate controls, drive modes.
- **Приложения (Apps)** — mini launcher.
- **Настройки (Settings)** — screen, phone, buttons, vehicle and maintenance; JSON themes support
  custom colors and shadows.
- Bluetooth updates use Android's `PackageInstaller` after package, version and signer checks.
  See the [SPP protocol](docs/PROTOCOL.md) for compatibility details.

## Requirements

- Android 9 (API 28) head unit, platform-signed / system uid (the app is signed with the device platform key).
- Build toolchain (not bundled): JDK, Android SDK `platforms/android-28` and `build-tools/34.0.0`,
  and Eclipse `ecj.jar`.
- `classes2.dex` — the device-specific `bw.car` framework stub required by the packaged app.
  It is not redistributed.

## Build

```bash
export ANDROID_SDK_ROOT=/path/to/android-sdk
export ECJ_JAR=/path/to/ecj.jar
export PLATFORM_KEY=/path/to/platform.pk8
export PLATFORM_CERT=/path/to/platform.x509.pem
export CAR_STUB_DEX=/path/to/classes2.dex
./build.sh
```

`build.sh` runs aapt2 → ecj → d8 → zipalign → apksigner (no Gradle). It produces
`build/iJoyDash-v46_18.apk` and its byte-identical `.ijapk` copy for the companion's Bluetooth update flow.
The private signing key and proprietary stub are not included. This is a source-only release.

## Install

Sideload your locally built APK onto the supported head unit (system uid + platform signature). A boot receiver starts the
BT link service so the phone companion can connect even when the UI is closed.

## Architecture

- `MainActivity` + per-tab pages (`page_main/media/car/apps`, `DebugPage`, `PhonePage`).
- `MediaCenter` — stock media sources / sessions; `CarProps` — vehicle properties via `android.car`.
- `BtLinkServer` / `LinkService` — persistent SPP link to the companion (JSON-line protocol).
- `PhoneCenter` / `IJoyInCallService` / `CallOverlayActivity` — stock HFP/PBAP/telecom dialer.
- `Palette` / `Theme` — runtime theme engine (JSON themes, post-inflation recolor).

## License

MIT — see [LICENSE](LICENSE).
