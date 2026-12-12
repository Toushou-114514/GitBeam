<h1 align="center">GitBeam</h1>

<p align="center"><img src="icon.png" alt="icon" width="120"></p>

<p align="center">
  <b>繁體中文</b> ·
  <a href="README.zh.md">简体中文</a> ·
  <a href="README.en.md">English</a>
</p>

一款在安卓裝置上透過**本機 DNS 清洗**讓 GitHub 可連線的輕量小工具。

版本 **1.1.0** · Material 3 介面 · 套件名稱 `com.gitbeam.android` · minSdk 26 · targetSdk 33

## 原理

應用程式註冊本機 VPN 介面，只接管 DNS（查詢送往 `10.111.222.2`）：GitHub 相關網域透過 DoH 取得真實位址，再以真實 TLS 握手測速排序後回傳；其他網域照樣轉送給原本的 DNS。網頁流量不經由代理。

加速範圍：`github.com` 所有子網域、`githubusercontent.com`、`githubassets.com`、`github.io`、`ghcr.io`、`git.io` 等，以及自行新增的自訂網域。預設封鎖 AAAA，強制使用 IPv4。

## 安裝

前往 **[發布頁面](https://github.com/Toushou-114514/GitBeam/releases/latest)** 下載檔案 `GitBeam.apk`

安裝 `GitBeam.apk`

大功告成

## 功能

- Material 3 介面：頂欄、底部導覽、卡片、Material 開關、對話框與 Snackbar，明暗兩套配色，可跟隨系統
- DoH：DNSPod / 阿里 / Cloudflare / Google，固定 IP + 真實 SNI 與憑證驗證，全部失敗時回退內建位址表
- IP 優選（TLS 握手測速）、AAAA 開關、快取 5 / 10 / 30 / 60 分鐘
- 首頁連線測試：比對系統 DNS 與 DoH，並對 GitHub 做真實 HTTPS 握手
- 自訂網域、診斷日誌、開機自動啟動、主題（跟隨系統 / 淺色 / 深色）、简体中文 / 繁體中文 / English

## 建置

需要 JDK、Android SDK platform 34、build-tools 34、Python 3。在 ARM 裝置上會透過 `qemu-x86_64-static` 執行 `aapt2` 與 `zipalign`。

```sh
python3 tools/fetch_deps.py --out .deps
ANDROID_HOME=/opt/android-sdk ./build.sh
# 產物：build/GitBeam.apk
```

`tools/fetch_deps.py` 會從阿里雲 Maven 鏡像取得固定版本的 Material 3 相依套件；`build.sh` 負責編譯資源、產生 R 類別、dex、對齊與簽章，全程不需要 Gradle。

## 使用注意

- 系統「私人 DNS」請關閉或設為「自動」，設成主名稱會繞過本應用程式。
- 首次開啟需授權 VPN；Android 13+ 也會要求通知權限。
- 只改 DNS 回應，實際下載速度仍取決於你到 GitHub 的線路。
- `keystore.jks`（密碼 `gitbeam`）為 debug 簽章，升級安裝時請保留。

## 關於

作者：[Toushou](https://github.com/Toushou-114514)
![ts](https://avatars.githubusercontent.com/u/219519717?v=4&size=64)
