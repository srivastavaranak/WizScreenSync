<div align="center">

# WiZ Screen Sync

**Real-time, zero-cloud-delay ambient lighting for Philips WiZ smart bulbs — natively on Android TV, Google TV, and Android Phones.**

[![Latest Release](https://img.shields.io/github/v/release/srivastavaranak/WizScreenSync?style=for-the-badge&color=6C63FF)](https://github.com/srivastavaranak/WizScreenSync/releases/latest)
[![Platform](https://img.shields.io/badge/Platform-Android%209%2B%20%7C%20Android%20TV-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/srivastavaranak/WizScreenSync)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org/)

<br/>

<a href="https://apps.obtainium.imranr.dev/redirect.html?r=obtainium://add/https://github.com/srivastavaranak/WizScreenSync">
  <img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="54" />
</a>

[Download APK](https://github.com/srivastavaranak/WizScreenSync/releases/latest) · [Features](#features) · [How It Works](#how-it-works) · [Build from Source](#build-from-source)

</div>

---

## Overview

**WiZ Screen Sync** turns any Android TV, Google TV, or Android phone into a local **HDMI Sync Box alternative** for Philips WiZ bulbs. Using Android's `MediaProjection` API and fire-and-forget **UDP packets on port `38899`**, it extracts the dominant screen color in real time and drives your lights over local Wi-Fi with zero cloud latency.

## Features

| Feature | Details |
| :--- | :--- |
| **Zero-Delay Local UDP** | Communicates directly with WiZ bulbs on `255.255.255.255:38899` (`getPilot` / `setPilot`) — no cloud, no account, no bridge. |
| **Adaptive Liquid Glass UI** | 2-column D-pad dashboard on **Android TV / Google TV** (with `LEANBACK_LAUNCHER` banner) and a portrait **Material You** UI on phones. |
| **Smart Color Engine** | 32×32 downscaled capture, automatic black letterbox bar detection, HSV saturation boost, and smooth lerp interpolation. |
| **4 Sync Presets** | **Cinematic**, **Vibrant**, **Hyper** (30 FPS gaming), and **Relax**, plus live sliders for Brightness Cap, Saturation, and Smoothing. |
| **Manual Bulb Control** | Network auto-discovery, manual IP entry, R/G/B/White connection test, Power On/Off, and 10 instant color presets. |
| **Background Service** | `mediaProjection` Foreground Service with a persistent **Stop Sync** notification action. |

## How It Works

```
Screen Frame (MediaProjection)
   └─▶ VirtualDisplay + ImageReader (32×32 RGBA_8888)
          └─▶ ColorEngine (Letterbox skip → HSV boost → Lerp)
                 └─▶ WizUdpClient (UDP :38899) ──▶ Philips WiZ Bulb
```

## Quick Install

1. Download **`WizScreenSync-PhoneAndGoogleTV.apk`** from the [**Latest Release**](https://github.com/srivastavaranak/WizScreenSync/releases/latest).
2. Install on your **Android 9+ phone** or sideload onto your **Android TV / Google TV**.
3. Ensure your device and WiZ bulb are on the **same local Wi-Fi network**.

### Auto-Update with Obtainium

1. Tap the **Get it on Obtainium** badge at the top (or open **Obtainium** → **Add App**).
2. Paste `https://github.com/srivastavaranak/WizScreenSync` if prompted, then tap **Add** → **Install**.

## Build from Source

- **Requirements**: Android Studio Ladybug+ · JDK 17 · Android SDK 36

```bash
git clone https://github.com/srivastavaranak/WizScreenSync.git
cd WizScreenSync
./gradlew assembleRelease
```

The signed APK is generated at `app/build/outputs/apk/release/app-release.apk`.
