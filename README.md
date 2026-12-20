# VPN Hotspot Gateway

Share your Android phone's VPN connection with every device connected to the phone's hotspot — no root required. Uses [Shizuku](https://shizuku.rikka.app/) to create a test TUN and ask the system to route hotspot traffic through it, so client devices don't need any proxy configuration.

## Features

- **VPN sharing over hotspot** via Shizuku (no root)
- **Manual proxy** (HTTP, HTTPS CONNECT, SOCKS5) with manual IP + port; leave IP blank to use the phone's current hotspot/LAN IP automatically
- **Quick Settings tile** to start/stop sharing without opening the app
- **Unrestricted battery** prompt to keep sharing stable when the screen is off
- **Auto-start sharing** when the app opens
- **Automatic GitHub update check** (latest release) with in-app update dialog
- **Vietnamese / English** interface, switchable in the sidebar
- Navy & mint UI with sidebar navigation, custom iOS-style switches, adaptive icon

## Requirements

- Android 10+ (minSdk 29)
- [Shizuku](https://shizuku.rikka.app/) running (Wireless debugging or ADB)
- The phone's VPN and Hotspot turned on before sharing

## Install

Download the latest APK from [Releases](https://github.com/Bkhangg/VPN-Hotspot-Gateway/releases/latest) and install it. Open the app, grant Shizuku permission once, then tap **Start VPN sharing**.

## Build

The project builds directly on-device (or on any machine with Android SDK build-tools, JDK 17 and Python 3) using `build.sh`:

```bash
bash build.sh
# output: build/app.apk
```

It uses `ANDROID_HOME`-style SDK at `~/android-sdk` (`android.jar` from platform 36, `aapt2`, `d8`, `apksigner`), compiles Java sources with `javac`, and signs with a keystore created at `~/.buddy/keys`.

Native helper source (Go, arm64) lives in `native/datapath/`; the prebuilt binary is bundled at `assets/datapath`.

## Package

`com.bkggds.vpnhostpot`

---

Build with ❤️ by BKggDs
