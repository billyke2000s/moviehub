# Status

Current state only. Keep this file to about one screen: overwrite it, do not add dated sections.
History is in [CHANGELOG.md](CHANGELOG.md); old status notes are in
[docs/history/STATUS.md](docs/history/STATUS.md).

_Last updated: 1 December 2026, on branch `claude/slim-experimental` (PR #270, not merged; published only as MovieHub Experimental)._

## Published

- **MovieHub 1.0.30**, the main app, is unchanged by this branch. The feed's `update.json` is
  authoritative.
- **MovieHub Experimental exp-18 slim (version code 22)**, published 1 December 2026 from this branch
  to `android-tv-experimental` by run 46602599139. Public `home.apk` downloaded and checked:
  5,865,692 bytes, SHA-256 `059c261d…86c3f5` matching `update.json`, package
  `local.tv.home.experimental`, same signing certificate as MovieHub 1.0.30, no native code.

## This branch: slim MovieHub Experimental

The box is a launcher, UI and player. The MovieHub server (separate project, not in this repo) finds
every link; the contract is [docs/SERVER_API.md](docs/SERVER_API.md), with a fixture-only mock
server in `android-tv-launcher/tests/MockMovieHubServer.java`.

- Live TV: one M3U and one XMLTV guide from the server; guide, CH+/CH−, mini-player, groups kept.
- Films/series: ExoPlayer; the server's link plays, failures are reported and the next link plays.
- Removed: VLC, Python/Chaquopy and scrapers, Rhino and provider modules, OTA packages, relay,
  Premiumize, Torrentio/MediaFusion/Comet, Xtream/free channels/Nuvio, and the repo's scraper tooling.
- Unsigned experimental release APK built on the branch: 6,066,960 bytes (was 124,506,577), no
  native code.

## Not yet verified

- Nothing on this branch has been installed on a real box (S905X5M, RK3566 or Fire TV Stick 4K),
  and no real MovieHub server exists yet: all server testing is against fixtures.
- ExoPlayer for films is not checked against real website links; formats it can't decode on a box
  (for example DTS/TrueHD audio) must be avoided by the server.
- CI on the branch (commit `a31cfe7`, run 46599253896): 143/143 device tests, ExoLiveTest 14/14
  and FilmPlayerTest 5/5 as MovieHub Experimental, signed-compatibility check passed. One earlier
  experimental run hung in FilmPlayerTest and was cut off at 25 minutes; it did not recur after a
  per-test timeout was added, and the cause is unknown.

## Code health

- Over the 700-line limit in AGENTS.md: `LiveTvScreen` (883), `LiveZapper` (824),
  `FilmPlayerActivity` (817, new), `ChannelDatabase` (759).
- Many screens reach directly into `MainActivity` fields; check callers before changing one.
