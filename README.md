<div align="center">

<img src="docs/assets/hero_banner.svg" alt="StikSound Android — Local WhatsApp Sound Sticker Studio" width="100%" />

<br />

[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![Android](https://img.shields.io/badge/Android-API%2024%2B-3DDC84?style=for-the-badge&logo=android&logoColor=black)](https://developer.android.com)
[![Local Processing](https://img.shields.io/badge/Processing-100%25%20On--Device-25D366?style=for-the-badge&logo=shield&logoColor=black)](#privacy--security-safeguards)
[![Codec](https://img.shields.io/badge/Output-H.264%20%2B%2048kHz%20AAC-FFB84D?style=for-the-badge)](#local-media-pipeline)

**Combine square-cropped images or animated GIFs with trimmed audio clips into WhatsApp-ready MP4 sound stickers — processed 100% locally on your Android device with zero server uploads.**

*Inspired by the open-source [StikSound](https://github.com/SilverFeit/StikSound) project.*

</div>

---

## ✨ Features

| Studio Module | Highlights |
| :--- | :--- |
| 🖼️ **1:1 Sticker Visual & GIF Stage** | Pick `PNG`, `JPG`, `WebP`, or animated `GIF` via zero-permission Android Photo Picker (up to 20 MB & 8000×8000 px). Drag to frame the 1:1 square, preview animated GIFs live, pick solid alpha-replacement colors (White, Black, Presets, or Custom HSV/Hex picker), and auto-cap output to an encoder-safe even resolution `≤ 512×512 px`. |
| 🎵 **Local Audio & MyInstants Fetcher** | Import `MP3`, `WAV`, `M4A`, `OGG`, or `AAC` locally (up to 25 MB / 3 min) or paste a public `https://myinstants.com` URL to securely extract and download the direct `.mp3` stream locally. |
| 🌊 **1024-Peak Interactive Waveform** | Decodes audio to 16-bit PCM and downsamples into **1024 amplitude peaks** rendered on a smooth Jetpack Compose `Canvas`. Switch between **5s \| 10s** presets (min `0.1s`), tap or drag the sliding window, resize edge handles, and audition in real time with a looping `MediaPlayer` preview + live amber playhead. |
| ⚡ **One-Tap Direct WhatsApp Share** | Render & save to `Movies/StikSound` and immediately launch **WhatsApp** or **WhatsApp Business** with the full 48 kHz AAC MP4 attached—complete with an account picker when both are installed, smart reuse caching when edits haven't changed, and graceful Android Share Sheet fallback. |
| 📦 **Portable `.stiksound.zip` Projects** | Save and reload self-contained `.stiksound.zip` project bundles storing `manifest.json` (crop offsets, trim `[start_ms, end_ms]`, preset, background hex) plus raw visual & audio assets. |

---

## ⚙️ Local Media Pipeline

<div align="center">
<img src="docs/assets/pipeline_flow.svg" alt="On-device MediaCodec and MediaMuxer pipeline" width="100%" />
</div>

1. **Video Encoding (`video/avc` H.264)**: Crops and composites static images—or decodes every animated GIF frame & Graphics Control Extension delay via a pure-Kotlin LZW GIF87a/89a decoder—onto an `EGL14` / `GLES20` surface feeding `MediaCodec` with nanosecond-exact `eglPresentationTimeANDROID` timestamps.
2. **Audio Resampling & Encoding (`audio/mp4a-latm` AAC-LC)**: Decodes only the trimmed `[startMs, endMs]` slice to PCM, linearly resamples any input rate/channel layout to **48 kHz stereo**, and encodes to 128 kbps AAC-LC.
3. **MP4 Muxing & Gallery Export**: Combines both tracks via `MediaMuxer` and publishes directly to `Movies/StikSound` using `MediaStore`.

---

## 💬 Using Your Sound Sticker in WhatsApp

- **Direct Share with Audio (1-Tap)**: Tap **WhatsApp** in the bottom studio bar (or **Share to WhatsApp (Audio)** after saving) to immediately send your MP4 with full 48 kHz AAC audio to any WhatsApp or WhatsApp Business chat.
- **Add to WhatsApp's Sticker Tray**:
  1. Open any WhatsApp chat.
  2. Tap the **Sticker** icon in the message bar.
  3. Tap **Create (+)** inside the sticker drawer.
  4. Select your saved MP4 from **`Movies/StikSound`** in Gallery.

---

## 🛡️ Privacy & Security Safeguards

- **Zero Server Uploads**: All image cropping, GIF decoding, PCM waveform extraction, H.264/AAC encoding, and MP4 muxing execute strictly on-device.
- **Strict MyInstants Allowlist**: Accepts only HTTPS links (and up to 3 verified redirect hops) on `myinstants.com` / `www.myinstants.com` with a 20-second timeout, 2 MB HTML limit, and 25 MB audio byte cap.
- **Path-Traversal Safe ZIP Extraction**: Loading `.stiksound.zip` validates every archive entry against canonical path boundaries (`../` blocked), entry count limits, and a 50 MB uncompressed cap.
- **Least-Privilege Permissions**: Uses Android Photo Picker, Storage Access Framework, `MediaStore`, and scoped `<queries>` for `com.whatsapp` and `com.whatsapp.w4b`—zero broad storage or package-query permissions.

---

## 🚀 Building the APK & Publishing Releases

### Build Locally with Gradle

```bash
# Assemble installable debug APK
./gradlew :app:assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk

# Run unit tests (validation, crop geometry, MyInstants allowlist, ZIP traversal, WhatsApp dispatch)
./gradlew :app:testDebugUnitTest --tests "com.example.StikSoundValidationTest" --tests "com.example.WhatsAppShareLogicTest"
```

### Automatic GitHub Release with APK

This repository includes a ready-to-use GitHub Actions workflow at `.github/workflows/release-apk.yml`. Once pushed to GitHub:

1. Create and push a version tag (or trigger the workflow manually from the **Actions** tab):
   ```bash
   git tag v1.0.0
   git push origin v1.0.0
   ```
2. GitHub Actions automatically compiles the Android APK and attaches **`StikSound-v1.0.0.apk`** directly to a new GitHub Release.

---

<div align="center">
<sub>Built with Kotlin, Jetpack Compose, Material Design 3, OkHttp, and Android Media APIs.</sub>
</div>
