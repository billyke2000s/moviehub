# MovieHub server API (version 1)

The contract between the slim MovieHub box app and your MovieHub server. The server finds every link;
the box only asks and plays. This file describes what the box sends and expects. It does not describe
how the server finds links.

Code: `ServerClient.java` (box side), `tests/MockMovieHubServer.java` (fixture server for tests),
`tests/ServerClientTest.java` (checks every call below).

## Basics

- **Base address**: typed in Settings → Setup → MovieHub server, for example `https://tv.example.org`
  or `http://192.168.1.10:8090`. A path prefix is allowed (`https://example.org/moviehub`). No login,
  `?` or `#` in the address.
- **Box token**: typed next to the address. Every API call sends `Authorization: Bearer <token>`
  and `X-MovieHub-Api: 1`. The token is stored encrypted on the box.
- **No redirects** on API calls: the box treats a 3xx as an error, so the token never reaches
  another host.
- **Timeouts**: 5 s to connect, 15 s between bytes.
- **Offline**: no connection, a timeout or any HTTP 5xx counts as "MovieHub server is offline".
  HTTP 401/403 means "this box's token was not accepted".
- JSON bodies are UTF-8. Unknown fields must be ignored by both sides.

## `GET /api/v1/status`

Reply `200`:

```json
{ "api": 1, "name": "Home server" }
```

`api` must be `1`; otherwise the box says the server speaks a different version. Used by the Help
page and the Setup "Test" button.

## `GET /api/v1/live/playlist.m3u`

One M3U for all of Live TV. Reply `200` with the playlist, or `304` when the box's
`If-None-Match` / `If-Modified-Since` still match (send `ETag` and/or `Last-Modified`). Limit: 64 MB.

```
#EXTM3U
#EXTINF:-1 tvg-id="BBCOne.uk" tvg-name="BBC One" tvg-logo="https://…/bbc1.png" tvg-chno="101" group-title="Entertainment",BBC One
https://tv.example.org/live/bbc1.m3u8?k=…
#EXTINF:-1 tvg-id="TVE.es" tvg-name="La 1" group-title="International",La 1
https://tv.example.org/live/la1.m3u8?k=…
```

- `tvg-id` matches the XMLTV `channel id` in the guide.
- `group-title` files the channel into a guide section; `International` (or a country name) goes
  under International.
- `tvg-chno` is not used yet: the box numbers channels itself, satellite style (101 BBC One …).
- Live stream URLs are played with **no extra headers**. Anything a stream needs (a User-Agent,
  Referer, cookies, tokens, PNG-wrapped segments, …) must be handled by the server, for example by
  pointing the URL at a server endpoint that proxies the stream. **The box has no stream relay.**
- The box asks for the list when Home or Live TV opens and it is over an hour old, and every
  12 hours in the background; answer `304` when nothing changed.
- Stream URLs are requested **without** the box token. If a URL points at your server, put your
  own access key in the URL.
- Failover for live channels is the server's job: when a channel stalls, the box reconnects to the
  same URL (with its normal reconnect limits), so a server endpoint that redirects to the current
  working stream gives automatic failover.

## `GET /api/v1/live/guide.xml.gz`

One gzip-compressed XMLTV guide, asked for after each channel-list check. Same `ETag`/`304`
rules. If the server is offline the box keeps its last guide. Limits: 64 MB compressed, 1 GB expanded.
The box keeps about the next day of programmes for channels in the playlist.

## `POST /api/v1/play`

Ask for a playable link for a film or episode.

```json
{ "tmdb": 1399, "type": "episode", "season": 1, "episode": 1,
  "max_height": 1080, "session": "abc", "failed": ["link-1"] }
```

- `type` is `movie` or `episode`; `season`/`episode` only for episodes.
- `max_height`: the tallest picture the TV shows (for example 1080 or 2160).
- `session` and `failed` are sent on retries: `session` is what the server returned last time,
  `failed` lists every `link_id` that failed for this title in this play attempt.

Reply `200`:

```json
{ "session": "abc", "link_id": "link-2", "url": "https://…/video.mp4",
  "user_agent": "Mozilla/5.0 …", "referer": "https://example.com/",
  "subtitles": [ { "url": "https://…/en.vtt", "language": "en" } ] }
```

Reply `404 {"error":"no_links"}` when there is nothing (more) to try; the box then tells the
viewer no link was found.

- `url` must be `http://` or `https://` and must play in Android's ExoPlayer (HLS, DASH, MP4,
  MKV/WebM with common codecs). Only `user_agent` and `referer` are sent with it.
- `subtitles` is optional; entries that are not http(s) are ignored.

## `POST /api/v1/report`

Tell the server a link failed. Reply `204` (any 2xx).

```json
{ "session": "abc", "link_id": "link-2", "tmdb": 1399,
  "reason": "decoder_error", "position_ms": 754000 }
```

`reason` is a short word such as `http_error`, `decoder_error`, `stalled` or `failed`. After
reporting, the box asks `/play` again with the failed `link_id` in `failed`.

## Mock server

```sh
bash android-tv-launcher/tests/run-core-tests.sh        # compiles it into build/core-tests
java -cp build/core-tests local.tv.home.MockMovieHubServer 8090 test-token [media-folder]
```

It serves fixed fixtures (three channels, a small guide, two links for TMDB 603 and one for
1399 S1E1). Files in `media-folder` are served at `/media/<name>` so emulator tests can play them.
It contains no link-finding or scraping code.
