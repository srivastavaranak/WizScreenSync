# WiZ Screen Sync (Phone + Android TV / Google TV)

Real-time screen color & brightness syncing for **Philips WiZ** smart bulbs over local Wi-Fi (UDP port `38899`) with zero cloud delay—built in Kotlin & Jetpack Compose with an adaptive **Liquid Glass** UI for both **Android phones** and **Android TV 9+ / Google TV**.

## Download Pre-Compiled APK
- **[Download Latest Release (`WizScreenSync-PhoneAndGoogleTV.apk`)](https://github.com/srivastavaranak/WizScreenSync/releases/latest)** — works on both Android 9+ phones and Android TV / Google TV.

## Features
- **Local UDP Auto-Discovery & Control (`38899`)**: Scan your Wi-Fi network for WiZ bulbs or enter an IP manually, test with an R/G/B/White cycle, toggle power, or pick manual colors & brightness.
- **Background Screen Capture (`MediaProjection` + Foreground Service)**: Captures at a lightweight 32×32 downscaled grid with low CPU/battery usage and a persistent notification with a **Stop Sync** action.
- **Smart Color Engine**: Ignores black letterbox bars, boosts saturation in HSV space, and smoothly interpolates (lerp) RGB & dimming values.
- **4 Sync Modes**: *Cinematic*, *Vibrant*, *Hyper*, and *Relax* + fine-tune sliders for Brightness Cap, Saturation Boost, and Smoothing Speed.
- **Adaptive Phone & TV UI**:
  - **Phone**: Single-column touch UI with dynamic Material You theming.
  - **Android TV / Google TV**: 2-column Apple TV–style Liquid Glass dashboard, D-pad focus spring animations, Left/Right remote slider controls, and Leanback launcher banner.

## Requirements
- Android 9.0+ (API 28) — physical device or Android TV / Google TV
- Android Studio Ladybug+ & JDK 17 to build from source

## Build from Source
```bash
./gradlew assembleRelease
```
The APK is output to `app/build/outputs/apk/release/app-release.apk`.
