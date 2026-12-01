# Security

Current state of the slim app. The box runs no provider code: no scrapers, Python, JavaScript
engine or stream relay. Every channel and film link comes from the owner's MovieHub server
([docs/SERVER_API.md](docs/SERVER_API.md)). Notes on the removed provider code are on `main`.

## The MovieHub server and its box token

- The server address and box token are typed in Settings → Accounts → MovieHub server (or sent
  from a phone, below). The token is stored encrypted (`Secrets`); the address in preferences.
- The token is sent as `Authorization: Bearer` only to the configured server. API calls follow no
  redirects, so it cannot be carried to another host. Media links (channels and films) are
  requested **without** the token; a server that serves its own streams must put its own access
  key in those links.
- An `http://` server address is allowed for a server on the home network. The token then crosses
  the home network unencrypted, so use `https://` for anything reachable from outside.
- Every link the server sends is played as given (http or https). The box trusts its own server;
  a compromised server could send the box any media link, but no code: links are played by
  ExoPlayer, never executed.
- A server reply is size-bounded (256 KB for JSON, 64 MB for the channel list and the compressed
  guide, 1 GB expanded guide). Malformed replies are rejected without changing saved channels.

## Accounts and secrets

- No credentials, API keys, signing keys or firmware images are committed to this repository.
- The TMDB key, the box token and recent playback are encrypted with AES-GCM using a device-bound
  Android Keystore key (`Secrets`). Read values are cached in memory until the app closes.
- Channel stream addresses are stored encrypted in the channel database.
- `android:allowBackup="false"`, so app data is not copied into Android backups.
- Diagnostic logging (`Diagnostics`, logcat tag `MovieHub`) records only where a failure happened
  and the exception type, never messages, URLs or tokens. Engineer view shows the server by host
  name only.

## Network

- The manifest allows cleartext traffic for a home-network server and its streams.
- Bearer tokens in `Network` (TMDB) are only sent over HTTPS to the host the request started on.
- The speed test downloads from `speed.cloudflare.com` only when asked.

## Entering details from a phone

Settings → Accounts → MovieHub server and TMDB show a QR code for typing the details on a phone
(`PhoneEntry`, `PhoneKeyPanel`). While that screen is open the TV runs a small web page:

- Bound only to the TV's private home-network IPv4 address, on a random port; answers a random
  128-bit path (or the short address after a 6-digit code) and only private or link-local clients.
- Requests are limited to 8 KB. The page closes after one accepted set of details, 20 rejected
  tries, 5 minutes, or when the TV leaves that screen.
- Details travel over the home network as plain HTTP, so this suits a private home network, not
  shared Wi-Fi. Typing with the remote remains available.

## App updates

- Updates come from the public release feed of the app's own identity (MovieHub Experimental:
  `android-tv-experimental`). No token is sent to it.
- Before installing, the app verifies the SHA-256 checksum, the package name, an increasing version
  code and that the signing certificate matches the installed app, then hands the file to
  Android's installer, which asks the user. No silent install, no root.
- The permanent signing key is stored only in GitHub Actions secrets; keep an offline backup. See
  [android-tv-launcher/UPDATES.md](android-tv-launcher/UPDATES.md).

## Permissions

| Permission                 | Why                                                     |
| -------------------------- | ------------------------------------------------------- |
| `INTERNET`                 | Server, TMDB, streams, updates                          |
| `REQUEST_INSTALL_PACKAGES` | Installing verified app updates                         |
| `REQUEST_DELETE_PACKAGES`  | Uninstalling apps from All Apps (Android asks the user) |

## Scam messages in streams

Streams come from third parties, so one could show a fake "call this number" message. The first
time MovieHub opens it shows a short "Staying safe" notice (also in Settings → System): MovieHub
never asks you to leave the app while watching.

## Reporting a problem

Do not put credentials, tokens or private server addresses in a public issue. Contact the
repository owner privately through GitHub.
