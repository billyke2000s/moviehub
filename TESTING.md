# Testing

Current state of the slim app's tests. Tests for the removed on-box providers, scrapers, relay and
VLC player are on `main` and in git history; older notes are in
[docs/history/TESTING.md](docs/history/TESTING.md).

## Core checks (fast, run these locally)

Plain-Java rules that need no Android: playlists and URLs, network limits, channel search and
identity, guide matching and numbering, skips, live stall/reconnect rules, Continue watching,
playback end, subtitle style, ratings, catalogue cache, track names, the phone entry page, Help's
rules (`MenuWordsTest`), phone scale, and the **server contract** (`ServerClientTest`).

```sh
bash android-tv-launcher/tests/run-core-tests.sh
```

It compiles the listed classes with `javac` and runs 26 test classes; each prints "N … checks
passed" and any failure stops the script.

`ServerClientTest` runs `ServerClient` against `tests/MockMovieHubServer` (the JDK's own HTTP
server, fixtures only): address checks, the JSON reader/writer, status, wrong token (401), the
channel list with ETag/304 and a size limit, the gzip guide and cancelling a download, film and
episode `/play` requests, `/report`, the retry carrying `session` and `failed`, "no more links"
(404), HTTP 503 and a closed port counting as offline, and recovering. It does not test a real
MovieHub server.

The mock server can also run on a PC for emulator testing (see
[docs/SERVER_API.md](docs/SERVER_API.md#mock-server)).

## Device tests

Instrumentation tests drive the real app with D-pad key events on an emulator. Server responses and
streams are loopback fixtures with generated media (`androidTest/assets`), so they **do not** prove
that a real MovieHub server, TMDB account or website works.

```sh
bash android-tv-launcher/tests/run-device-tests.sh       # needs a running emulator or device
bash android-tv-launcher/tests/run-experimental-tests.sh # ExoLiveTest and FilmPlayerTest, experimental identity
```

CI runs both on an API 28 `tv_1080p` emulator (x86_64 build). The "Verify real SQLite, encryption,
migrations and pagination" step runs **every** device test.

| Test | Covers |
| ---- | ------ |
| `FilmPlayerTest` | The film player with a loopback server: plays the server's link and skips with the remote; a broken link is reported and the next one plays (retry carries `session` and `failed`); no links shows "Can't play this" without retrying; a closed port shows "MovieHub server is offline"; Back hides, asks, then leaves. |
| `ChannelImporterTest` | No server: nothing downloaded. Server list imported with the box token, then 304 reused, kept when the server is offline or refuses the token; old provider channels removed only once the server's list arrives; legacy cache migration. |
| `CombinedEpgTest`, `EpgImporterTest` | The guide from the server path with ETag/304, invalid or failed updates keeping the cached guide, matching and country rules. |
| `ExoLiveTest`, `LiveControlsTest`, `LiveGuideTest`, `LiveExtrasTest` | Live TV on ExoPlayer: guide, full screen and mini-player sharing one player, reconnect limits, copies of a channel, pause and Back to live, CH+/CH−, banner buttons without colour keys. |
| `SettingsStyleTest`, `TvNavigationTest`, `DiagnosticsTest`, `SafetyNoticeTest` | Settings tabs and cards (MovieHub server card, no old provider screens), navigation, Engineer view, the safety notice. |
| Others | Home and dock, Apps screen, catalogue rows and paging, artwork caches, For you, series next-episode rules, phone layout, secrets. |

Tests call app members directly (same package, no reflection), so the compiler catches renames.
Some tests save screenshots (`UiEvidence.capture`) that CI uploads with the reports.

### Device-test reliability

In October 2026 eight parallel runs of the whole suite passed after fixing focus and Back timing
issues. If a device test fails, treat it as real: read its annotation (CI lists each failed test
with `tests/report-test-failures.py`) and compare with unchanged `main` before calling it unrelated.

## What no automated test covers

- A real MovieHub server, and whether the links it sends play on a real box.
- TMDB with a real account, installing and updating on the actual TV boxes (S905X5M, RK3566,
  Fire TV Stick 4K), and how the screens look on a real TV.
- Formats ExoPlayer cannot decode on a particular box (for example DTS or TrueHD audio without
  hardware support): the server must send formats the box plays.

Those need a manual check on the device before a release.
