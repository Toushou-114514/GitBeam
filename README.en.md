<h1 align="center">GitBeam</h1>

<p align="center"><img src="icon.png" alt="icon" width="120"></p>

<p align="center">
  <a href="README.md">繁體中文</a> ·
  <a href="README.zh.md">简体中文</a> ·
  <b>English</b>
</p>

A lightweight Android tool that makes GitHub reachable through **local DNS cleaning**.

Version **1.1.0** · Material 3 interface · package `com.gitbeam.android` · minSdk 26 · targetSdk 33

## How it works

GitBeam registers a local VPN interface and takes over DNS only (queries go to `10.111.222.2`): GitHub domains are resolved over DoH, ranked by a real TLS handshake, and returned; everything else is forwarded to the original DNS. Web traffic is not proxied.

Accelerated domains: all `github.com` subdomains, `githubusercontent.com`, `githubassets.com`, `github.io`, `ghcr.io`, `git.io`, etc., plus custom domains you add. AAAA answers are blocked by default to force IPv4.

## Install

Go to the **[release page](https://github.com/Toushou-114514/GitBeam/releases/latest)** and download `GitBeam.apk`.

Install `GitBeam.apk`.

Done.

## Features

- Material 3 interface: app bar, bottom navigation, cards, Material switches, dialogs and snackbars, with light / dark / system palettes
- DoH: DNSPod / AliDNS / Cloudflare / Google, pinned IPs with real SNI and certificate validation; built-in address table as a last resort
- IP optimisation by TLS handshake timing, AAAA toggle, 5 / 10 / 30 / 60-minute cache
- Home-screen connectivity test: compares system DNS with DoH and performs a real HTTPS handshake to GitHub
- Custom domains, diagnostic log, start on boot, themes (system / light / dark), 简体中文 / 繁體中文 / English

## Build

Requirements: JDK, Android SDK platform 34, build-tools 34, Python 3. On ARM hosts `aapt2` and `zipalign` are run through `qemu-x86_64-static`.

```sh
python3 tools/fetch_deps.py --out .deps
ANDROID_HOME=/opt/android-sdk ./build.sh
# output: build/GitBeam.apk
```

`tools/fetch_deps.py` downloads the pinned Material 3 dependency closure from the Aliyun Maven mirrors, then `build.sh` compiles resources, generates the R classes, dexes, aligns and signs the APK. No Gradle needed.

## Notes

- Turn **Private DNS** off or set it to Automatic; a hostname setting bypasses this app.
- Accept the VPN permission prompt on first launch; Android 13+ also asks for notification permission.
- DNS only: actual transfer speed still depends on your link to GitHub.
- `keystore.jks` (password `gitbeam`) is the debug signing key — keep it to upgrade later.

## About

Author: [Toushou](https://github.com/Toushou-114514)
![ts](https://avatars.githubusercontent.com/u/219519717?v=4&size=64)
