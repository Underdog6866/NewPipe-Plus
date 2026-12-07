<p align="center"><a href="https://github.com"><img src="assets/new_pipe_icon_5.png" width="150"></a></p> 
<h2 align="center"><b>NewPipe (Unofficial Fork with YouTube Account Support)</b></h2>
<h4 align="center">A lightweight Android streaming front-end enhanced with YouTube account integration, feeds, and watch history synchronization.</h4>

<p align="center">
<a href="https://www.gnu.org/licenses/gpl-3.0" alt="License: GPLv3"><img src="https://img.shields.io/badge/License-GPL%20v3-blue.svg"></a>
<a href="https://github.com" alt="Build Status"><img src="https://img.shields.io/badge/Build-Passing-brightgreen.svg"></a>
<a href="https://github.com" alt="Fork Status"><img src="https://img.shields.io/badge/Fork-Unofficial-orange.svg"></a>
</p>

---

> [!IMPORTANT]
> <b>DISCLAIMER: THIS IS AN UNOFFICIAL FORK OF NEWPIPE.</b>
> 
> This project is a custom fork of [NewPipe](https://github.com/TeamNewPipe/NewPipe) and is **not** maintained, endorsed, or affiliated with the official TeamNewPipe project.
> 
> "NewPipe" is a trademark of NewPipe e.V. This repository is strictly for personal and educational use as an open-source enhancement fork under the GPL-3.0 License.

---

## 🌟 Distinct Features in this Fork

This fork extends the official NewPipe codebase with native **YouTube Account Integration**, enabling seamless synchronization between your Google/YouTube account and NewPipe without sacrificing privacy or speed.

### 🔑 YouTube Account Authentication
- **Secure Web-Based Sign-In**: Authenticate your YouTube account using an integrated secure WebView screen (`Settings -> YouTube Account -> Sign In`).
- **Encrypted Session Management**: Session cookies (`SAPISID`, `__Secure-3PAPISID`, `LOGIN_INFO`) are managed locally in Android `SharedPreferences`.
- **Easy Logout**: Instantly wipe session credentials with a single tap.

### 📺 Dedicated "YouTube Home" Tab & Feeds
- **Personalized Home Tab**: Select the optional **YouTube Home** tab in NewPipe's tab settings.
- **Three Core Feeds**:
  1. **Recommendations Feed**: Powered by YouTube's InnerTube algorithm for your account.
  2. **Subscriptions Feed**: Direct access to videos from channels you follow on YouTube.
  3. **Watch History Feed**: View your account's YouTube watch history directly within NewPipe.
- **Anonymous Fallback**: If not signed in, seamlessly falls back to trending kiosk feeds.

### ⏱️ Bi-Directional Watch History & Playback Progress Sync
- **Real-Time Tracking (`YouTubeWatchHistoryTracker`)**: Automatically sends InnerTube playback stats and watchtime pings during ExoPlayer playback.
- **Playback States**: Correctly syncs `playing`, `paused`, `completed`, `stopped`, and seek positions back to your YouTube account.
- **Watch Progress Synchronization**: Keeps your YouTube account watch progress up to date so you can pick up where you left off across devices.

### 💡 Personalized Video Recommendations
- **Authenticated Video Details**: Video detail screens leverage account cookies via `YoutubeAuthenticatedExtractor` to show personalized recommendations related to the video being played.

---

## 📥 Installation

1. Download the latest `app-debug.apk` or `app-release.apk` from the **[Releases](releases)** page on GitHub.
2. Enable "Install from unknown sources" on your Android device if prompted.
3. Install the APK and enjoy your personalized YouTube experience on NewPipe!

---

## 🛠️ Building from Source

To build this fork locally:

1. Clone the repository:
   ```bash
   git clone <repository-url>
   cd NewPipe-0.29.3
   ```
2. Build using the Gradle wrapper:
   ```bash
   ./gradlew assembleDebug
   ```
   or for release:
   ```bash
   ./gradlew assembleRelease
   ```
3. The generated APK will be located at:
   - `app/build/outputs/apk/debug/app-debug.apk`
   - `app/build/outputs/apk/release/app-release-unsigned.apk`

---

## 📋 General NewPipe Features

Inherited from official NewPipe:
* Lightweight front-end for YouTube, PeerTube, SoundCloud, and Bandcamp.
* Watch videos up to 4K resolution.
* Background audio playback & Popup / Picture-in-Picture mode.
* Local playlists, channel subscriptions, and offline downloads.
* Open source software with zero Google Play Services dependency.

---

## ⚖️ License

This project is licensed under the **GNU General Public License v3.0** (GPLv3). See the [LICENSE](LICENSE) file for details.
