# Status

Current state only. Keep this file to about one screen: overwrite it, do not add dated sections.
History is in [CHANGELOG.md](CHANGELOG.md); old status notes are in
[docs/history/STATUS.md](docs/history/STATUS.md).

_Last updated: 1 December 2026, on branch `claude/slim-experimental` (PR #270, not merged, not published)._

## Published

- **MovieHub 1.0.30**, the main app, is unchanged by this branch. The feed's `update.json` is
  authoritative.
- **MovieHub Experimental**: nothing from this branch has been published to `android-tv-experimental`.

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
- `FilmPlayerTest` passed 5/5 in the normal device job, but hung in the experimental-identity job on
  its first CI run; a per-test timeout was added to diagnose it.

## Code health

- Over the 700-line limit in AGENTS.md: `LiveTvScreen` (883), `LiveZapper` (824),
  `FilmPlayerActivity` (817, new), `ChannelDatabase` (759).
- Many screens reach directly into `MainActivity` fields; check callers before changing one.
