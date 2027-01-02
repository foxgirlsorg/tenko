<div align="center">

<img src="assets/icon.png" width="120" alt="Tenko logo" />

<h1>TENKO</h1>

**A native Android music player for Navidrome.**

[![Website](https://img.shields.io/badge/Website-foxgirls.org-de6161?style=flat-square)](https://foxgirls.org)
[![Release](https://img.shields.io/github/v/release/foxgirlsorg/tenko?style=flat-square&color=de6161&label=Release)](https://github.com/foxgirlsorg/tenko/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.5-de6161?style=flat-square&logo=kotlin&logoColor=white)](build.gradle.kts)
[![Android](https://img.shields.io/badge/Android-8.0+-de6161?style=flat-square&logo=android&logoColor=white)](app/build.gradle.kts)
[![License](https://img.shields.io/badge/License-MIT-de6161?style=flat-square)](LICENSE)

</div>

---

Tenko plays the records on your own [Navidrome](https://www.navidrome.org/) server. It keeps a copy of the library on the phone, so browsing and searching are quick, and what you download plays without a connection. It is written in Kotlin with Jetpack Compose and Media3.

## Features

- **Your library on the phone**: search, smart playlists built from your own rules, and more than one server library
- **Offline**: download songs, albums or playlists, over Wi-Fi only if you like
- **Smart shuffle and radio**: songs that sound alike, from a song or an artist
- **Lyrics** that follow the voice word by word
- **Sound**: equalizer with AutoEq corrections, even loudness, crossfade, silence skipping and 24-bit output
- **In the car and around the house**: Android Auto, Google Cast and a home screen widget
- **Radio stations** kept on the server, sleep timer and share links
- **Scrobbling** to your server, and from there to Last.fm or ListenBrainz
- **In-app updates** from GitHub Releases, with the release notes

## Server

Tenko needs a Navidrome server. Some features depend on what the server can do:

| Feature | Needs |
| --- | --- |
| Controlling playback on your other devices | The [foxgirls.org Navidrome fork](https://github.com/foxgirlsorg/navidrome) |
| Blocked artists | The [foxgirls.org Navidrome fork](https://github.com/foxgirlsorg/navidrome) |
| Similarity by sound | A sonic similarity plugin such as [AudioMuse-AI](https://github.com/NeptuneHub/AudioMuse-AI) |

Without the plugin, smart shuffle and radio use what the server calls similar, and then your own shelves.

## Download

Get the APK from [GitHub Releases](https://github.com/foxgirlsorg/tenko/releases). It is built for `arm64-v8a` and runs on Android 8.0 or newer. Open Tenko and sign in with your server's address and your account.

## Building

You need JDK 17 and the Android SDK with platform 37.0.

```bash
git clone https://github.com/foxgirlsorg/tenko.git
cd tenko
scripts/build.sh release   # app/build/outputs/apk/release/app-release-unsigned.apk
scripts/build.sh test      # unit tests
```

The release APK is unsigned. Sign it with your own key before installing it.

On GitHub, a push to `main` leaves a signed APK with the run, and a tag `vX.Y.Z` that matches `versionName` publishes it as a release. Both need the repository secrets `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD`.

## License

[MIT](LICENSE)
