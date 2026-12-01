# Architecture

How the slim MovieHub app is built. The box is a launcher, a UI and a player; **every link comes from
the MovieHub server** (contract: [docs/SERVER_API.md](docs/SERVER_API.md)). The box contains no
scrapers, no Python, no JavaScript engine and no stream relay. The pre-slim design (on-box
providers, VLC, Premiumize) is described in this file on `main` and in git history.

## The big picture

```
                     ┌───────────────────────────┐
 Android ─ HOME ───▶ │ MainActivity (launcher)   │  Home, app dock, apps, TMDB browse/search,
                     │ every screen, async()     │  My list, Continue watching, Settings, Help
                     └──────┬─────────────┬──────┘
                Live TV     │             │  Play a film or episode
                ┌───────────▼───┐   ┌─────▼──────────────────┐
                │ LiveStage +   │   │ FilmPlayerActivity     │
                │ ExoLive       │   │ (ExoPlayer)            │
                │ (ExoPlayer)   │   └─────┬──────────────────┘
                └───────┬───────┘         │ POST /play, POST /report
   M3U + XMLTV (ETag)   │                 │
                ┌───────▼─────────────────▼──────┐
                │ ServerClient  ── box token ──▶ │  MovieHub server (separate project)
                └────────────────────────────────┘
```

Two activities: `MainActivity` registers for `HOME`/`LEANBACK_LAUNCHER` and draws every browsing
screen and Live TV; `FilmPlayerActivity` plays one film or episode. Both players are Media3
ExoPlayer. The app has no native code, so the one APK installs on ARM32 and ARM64 firmware
(minSdk 25: Android 7.1, Fire TV Stick 4K).

When the server is offline, Home, the dock, other apps, My list, Continue watching and the Live TV
channels and guide already downloaded keep working. Films say "MovieHub server is offline", and
Help says so in plain words.

## The server link

| File | Responsibility |
| ---- | -------------- |
| `ServerClient` | The five calls in SERVER_API.md: status, channel list, guide, play, report. Plain Java (JVM-tested against `tests/MockMovieHubServer`). Sends the box token only to the configured server, follows no redirects on API calls, 5 s connect / 15 s read, records online/offline for the UI. |
| `ServerJson` | Small JSON reader/writer for those replies (plain Java). |
| `ServerSetup` | The server address (preferences) and box token (`Secrets`), and a client for them. Set in Settings → Accounts → MovieHub server, by remote or phone QR (`PhoneKeyPanel`). |
| `ChannelImporter`, `ChannelSync` | Downloads the server's one M3U (ETag/304) into `ChannelDatabase` as source `server`, then the guide. Runs when Home or Live TV opens and the list is over an hour old, after an app update, and every 12 hours (WorkManager). Offline keeps the previous channels. |
| `CombinedEpg`, `EpgImporter`, `EpgMatch`, `EpgLookup` | The server's XMLTV guide, cached on the box (ETag/304) and matched to channels; yesterday to seven days ahead kept. |
| `ServerPlayback` | Starts a film or episode: saves it to Continue watching and opens `FilmPlayerActivity` with the TMDB id (and season/episode). Holds the episode playing for "Up next". |
| `FilmPlayerActivity` | Asks the server for a link, plays it from the resume point with the link's User-Agent/Referer and subtitles. An error, a 30 s stall, a 30 s slow start or an early end is reported and the next link is asked for, carrying on from the same place (at most 10 per attempt). "Try another link" in the More menu does the same. Separate panels for "no link found" and "server offline". |

## Live TV

| File | Responsibility |
| ---- | -------------- |
| `LiveTvScreen`, `GuideFrame`, `GuideRows`, `GuideMenu`, `KeyBar`, `LiveTvPanels`, `GuidePicture` | The Sky-style guide: numbered menu (All Channels, sections, International and channel groups), eight channels per page, programme rows, on-screen buttons (no colour swatches), search, reminders, mini-player in the corner. |
| `LiveStage`, `ExoLive`, `ExoMenus`, `ExoLiveLog`, `ExoLiveTracks` | Live TV's one screen and its one ExoPlayer, shared by the full screen and the guide picture. A channel's address plays as it is; reconnects go back to the same address (the server can redirect to a working stream). |
| `LiveZapper`, `SkyOverlay`, `SkyNumbers`, `GuideOrder`, `ChannelNumbers`, `ChannelIdentity`, `ChannelCategory` | Satellite-box behaviour: CH+/CH− move one channel, number entry, banner, channel numbers (101 BBC One …) and sections. Duplicate entries of a channel become copies with automatic failover. |
| `LiveStallRules`, `LiveRestartBudget`, `LiveBuffering`, `LiveProgress` | Buffering, dead-stream and reconnect limits (plain Java, core-tested). |
| `ChannelDatabase`, `ChannelSchema`, `ChannelGuideStore`, `ChannelQuery` | On-device SQLite channels, guide and search. |

## Launcher, browse and library

| File | Responsibility |
| ---- | -------------- |
| `MainActivity`, `TvActivity`, `SidePanel` | Lifecycle, navigation, `async(job, done)` (results dropped if the screen changed), shared widgets and the app's pop-up panel. |
| `HomeScreen`, `AppDock`, `AllApps`, `ForYou` | Home, the dock of installed apps, the Apps screen, the "For you" shelf. |
| `CatalogueRows`, `CatalogueScreens`, `CatalogueOptions`, `CatalogueSearch`, `TmdbCategories`, `TitleDetails`, `SeriesScreens` | TMDB browse, search, title pages, seasons and episodes. |
| `LibraryScreens`, `ContinueWatching`, `ResumePoint`, `PlaybackEnd`, `SeriesPlayback`, `EpisodeOrder`, `VodResume` | My list, Continue watching, resume points, watched marks, the next aired episode. |
| `PosterCards`, `PosterFeed`, `PosterTitle`, `Artwork`, `ArtworkDiskCache`, `BackdropView` | Posters and artwork. |
| `MediaRepository`, `Network`, `Secrets` | TMDB API, bounded HTTP, Keystore-encrypted secrets (TMDB key, box token). |

## Settings, Help and updates

Settings has five tabs: **Accounts** (MovieHub server, TMDB), **Appearance** (featured row, 24-hour
clock), **Playback** (resume, picture quality, audio/subtitle language, subtitle style), **System**
(automatic updates, check for update, Help, Android settings, safety notice) and **Setup** for
whoever looks after the box (clear watch history, Engineer view, TMDB credit).

| File | Responsibility |
| ---- | -------------- |
| `HelpPage`, `HelpChecks` | The family's page: no internet, MovieHub server not answering / not set up / box not recognised, internet too slow (lower picture quality), storage full, update ready; each with one fix, plus a speed test. Rules in plain Java. |
| `Troubleshooting`, `SpeedTest`, `Timings`, `ErrorLog` | Engineer view: speed test, connection checks (internet, TMDB, server), server state and last channel update, playback timings, the Live TV player log, recent errors. |
| `UpdatePrompt`, `AppUpdates`, `UpdateFeeds`, `UpdateApkProvider` | App self-update from the release feed of the app's own identity (experimental: `android-tv-experimental`), APK checked against the installed signing certificate. |

## How a screen is built

Screens are built in code. A feature method calls `activity.screen(title, back)`, adds widgets
from `TvActivity`, and does network or disk work through `activity.async(job, done)`; `done` runs
only if the viewer is still on that screen.

## Where data is stored

- `SharedPreferences "ui"`: preferences, favourites, watched episodes, picture quality.
- `SharedPreferences "server"`: the server address. The box token is in `Secrets` (`accounts`).
- `SharedPreferences "positions"`: resume points by title. `recentPlayback` (encrypted): history.
- SQLite `ChannelDatabase`: channels and guide. `files/programme-guide/epg.xml.gz`: cached guide.
