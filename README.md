# MovieHub

**Films, series and live TV, together on your Android TV.**

MovieHub brings browsing, playback, a live-channel guide and your installed TV apps into one remote-friendly launcher, and picks up where you left off.

MovieHub is an independent app. **It does not host films, series or live channels, and it is not a streaming subscription.** The box gets its channel list, programme guide and film links from a MovieHub server that whoever looks after the box runs (see [docs/SERVER_API.md](docs/SERVER_API.md)). Availability varies.

[![Android 7.1+](https://img.shields.io/badge/Android-7.1%2B-3DDC84?logo=android&logoColor=white)](https://www.android.com/tv/)
[![MIT license](https://img.shields.io/badge/License-MIT-blue)](LICENSE)
[![Latest release](https://img.shields.io/github/v/release/billyke2000s/moviehub?style=flat-square&label=Latest%20version)](https://github.com/billyke2000s/moviehub/releases/latest)

**[Download MovieHub (APK)](https://github.com/billyke2000s/moviehub/releases/download/android-tv-latest/home.apk)** · [See the latest release](https://github.com/billyke2000s/moviehub/releases/latest) · [Report a problem](https://github.com/billyke2000s/moviehub/issues)

## Install MovieHub

MovieHub is made for **Android TV devices running Android 7.1 or newer**, including the Fire TV Stick 4K (1st gen, Fire OS 6), where it runs as a normal app because Fire OS keeps its own home screen. Device tests in CI still run on Android 9 (API 28) only. Its standard APK includes support for both 32-bit and 64-bit ARM Android firmware.

1. Download **home.apk** using the button above, or open the **Downloader** app on your TV device and enter code **5881724**.
2. Open the downloaded file and allow installation from that source if Android asks.
3. Launch MovieHub and follow the on-screen setup.
4. In **Settings → Accounts**, set up the **MovieHub server** (its address and this box's token) and your **TMDB** key.

If you already have MovieHub installed, use its **Update** button when a newer signed version is available. You normally don't need to uninstall it first.

## What can you do?

| | |
| --- | --- |
| **Find something to watch** | Browse films and series by title, genre and other filters. Artwork and descriptions come from TMDB. |
| **Watch live TV** | Browse the server's channels in a satellite-style guide, with International and channel groups. |
| **Just press Play** | The MovieHub server finds a link. If it fails, MovieHub asks for the next one by itself and carries on where it stopped. |
| **Keep your place** | Save favourites and use My list and Continue watching. |
| **Open your other apps** | Get to installed Android TV apps without leaving the launcher. |

Live TV and films both play on Android's ExoPlayer. Not every stream or audio format works on every device.

## Set up your services

Go to **Settings → Accounts**:

- **MovieHub server:** the server's address and this box's token. Type them with the remote or use your phone. Without it, Home and your apps still work; Live TV, films and series need it.
- **TMDB:** an API key for film and series information. **TMDB provides information, not streaming access.**

## Using MovieHub

**Films and series:** open a title and select Play (or pick an episode). If a link doesn't work MovieHub tries the next one; **More → Try another link** does it by hand.

**Live TV:** choose a channel in the guide. Use the on-screen buttons at the bottom (press BACK to reach them); remotes with real colour keys can press them directly. CH+ and CH- move one channel at a time. Up from the top row reaches the mini-player (OK goes back to that channel); Up again carries on to the previous page. You can open audio and subtitle options from the player.

**Help:** go to **Settings → System → Help** for common problems such as missing internet, the MovieHub server not answering, or films that keep stopping to load. Technical information lives under **Settings → Setup → Engineer view**.

### Updates

When a newer signed release is available, MovieHub shows **Update** near Settings. It checks the download before handing installation to Android. If an update is not offered, check the [releases page](https://github.com/billyke2000s/moviehub/releases/latest); development work in an open pull request is **not** an app update.

There is also a separate [MovieHub Experimental](https://github.com/billyke2000s/moviehub/releases/tag/android-tv-experimental) app for testing changes. It installs alongside the main app and keeps separate data. Use the ordinary download above unless you specifically want a test version.

## Questions and problems

**A channel or film won't play.** Links come from websites through the MovieHub server and can expire or use an unsupported format. MovieHub asks the server for another link by itself; if it says "MovieHub server is offline", the server needs looking at, not the box.

**I can't see films or series.** Check your TMDB setup and internet connection. MovieHub uses TMDB for catalogue information.

**I can't install the APK.** Check Android version, available storage and whether your device has allowed installation from the app you used to download it. Use the standard APK, not an emulator-only build.

**I found a bug.** [Open a GitHub issue](https://github.com/billyke2000s/moviehub/issues) with the MovieHub version, Android device and steps to reproduce it. Please remove passwords, playlist URLs containing tokens and other personal details.

## For developers

MovieHub is open source. Build instructions, implementation notes and verification history are kept separately from this user guide.

| Document | Contents |
| --- | --- |
| [Development](DEVELOPMENT.md) | Local build, code conventions and contributing |
| [Architecture](ARCHITECTURE.md) | How the Android app and services are organised |
| [Testing](TESTING.md) | Tests and what they do (and do not) prove |
| [Updates](android-tv-launcher/UPDATES.md) | Signed publishing and the updater feed |
| [Status](STATUS.md) | Current release, known limits and open work (one page) |
| [Changelog](CHANGELOG.md) | Changes by version |
| [Security](SECURITY.md) | Credential handling and vulnerability reporting |
| [Contributor instructions](AGENTS.md) | Rules for making changes to this repository (the one rulebook for AI tools) |

## Content and privacy

MovieHub does not host, store or distribute movies, episodes, channels or streams. Links reach the box through its MovieHub server from third parties; you are responsible for accessing only content you are entitled to use. MovieHub is not affiliated with broadcasters, streaming brands or source providers.

Connected account details are kept on the device using the app's protected storage. See [Security](SECURITY.md) for implementation details and how to report a vulnerability privately.

## Licence and credits

MovieHub is released under the [MIT License](LICENSE). Film and series information comes from [The Movie Database (TMDB)](https://www.themoviedb.org/); MovieHub is not endorsed or certified by TMDB. The Live TV interface uses the Hind typeface under the [SIL Open Font License](android-tv-launcher/app/src/main/assets/fonts/Hind-OFL.txt).

---

**[Download MovieHub](https://github.com/billyke2000s/moviehub/releases/download/android-tv-latest/home.apk)** · [Releases](https://github.com/billyke2000s/moviehub/releases) · [Issues](https://github.com/billyke2000s/moviehub/issues)
