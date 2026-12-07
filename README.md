<p align="center"><a href="https://github.com"><img src="assets/new_pipe_icon_5.png" width="150"></a></p> 
<h1 align="center"><b>NewPipe+</b></h1>
<h3 align="center">An enhanced, lightweight Android streaming client with native YouTube account integration, feeds, and real-time watch history synchronization.</h3>

<p align="center">
<a href="https://www.gnu.org/licenses/gpl-3.0" alt="License: GPLv3"><img src="https://img.shields.io/badge/License-GPL%20v3-blue.svg"></a>
<a href="https://github.com" alt="Build Status"><img src="https://img.shields.io/badge/Build-Passing-brightgreen.svg"></a>
<a href="https://github.com" alt="Fork Status"><img src="https://img.shields.io/badge/Fork-Unofficial-orange.svg"></a>
</p>

---

> [!IMPORTANT]
> <b>DISCLAIMER: THIS IS AN UNOFFICIAL FORK OF NEWPIPE.</b>
> 
> **NewPipe+** is an unofficial custom fork of [NewPipe](https://github.com/TeamNewPipe/NewPipe) and is **not** maintained, endorsed, or affiliated with TeamNewPipe or NewPipe e.V.
> 
> "NewPipe" is a registered trademark of NewPipe e.V. This repository is strictly for open-source educational and personal use under the GPL-3.0 License.

---

## 🌟 What makes NewPipe+ special?

**NewPipe+** extends original NewPipe with full, optional **YouTube Account Integration**. It allows you to access your personal YouTube recommendations, subscriptions feed, watch history, and sync your live video watching progress back to your YouTube account—all while preserving NewPipe's lightweight, ad-free experience.

### 🔑 Key Features in NewPipe+

- 🔐 **YouTube Account Authentication**: Sign in via integrated webview (`Settings -> YouTube Account`). Session cookies are stored locally and encrypted.
- 📺 **Dedicated "YouTube Home" Tab**: Switch between your personalized **Recommendations**, **Subscriptions**, and **Watch History** feeds seamlessly.
- ⏱️ **Bi-Directional Watch History & Progress Sync**: Real-time InnerTube tracking updates your YouTube watch history and saves video playback progress (`playing`, `paused`, `completed`, `seek`) to your account.
- 💡 **Personalized Video Recommendations**: Get account-tailored related video recommendations directly on the video player screen.
- 🛡️ **Privacy & Flexibility**: Logging in is completely optional! You can use NewPipe+ totally anonymously anytime.

---

## 📥 Installation

1. Download the latest `NewPipe+-v0.29.3-account-unofficial.apk` from the **[Releases](releases)** section on GitHub.
2. Enable "Install from unknown sources" on your Android device if prompted.
3. Install the APK and enjoy your personalized YouTube experience!

---

## 🛠️ Building from Source

To build **NewPipe+** locally:

```bash
# Clone the repository
git clone <repository-url>
cd NewPipe-0.29.3

# Build debug APK
./gradlew app:assembleDebug

# Build release APK
./gradlew app:assembleRelease
```

---

## ⚖️ License

Licensed under the **GNU General Public License v3.0** (GPLv3). See [LICENSE](LICENSE) for details.
