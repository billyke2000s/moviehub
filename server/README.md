# MovieHub home server

The home server runs the Live TV and film source probes once daily at 04:17 UTC. It
records what responded, retries Live TV failures after five minutes, and keeps the existing
Forgejo issues and phone alerts. A local coding model can prepare a patch for an enabled
provider after a repeated failure. For configured VOD playback, the server boots Android in the background, opens MovieHub
and stores screen evidence alongside player results.

New installs: someone types your Downloader code → "Enter login" → the code your phone just made →
the APK downloads. The code works once, for 5 minutes.

Items marked **[check]** are commands I could not run from here. Check them against the tool's own
docs the first time.

## Quick setup (one command)

On the Proxmox host shell (as root):

```sh
curl -fsSL https://raw.githubusercontent.com/billyke2000s/moviehub/main/server/bootstrap/host.sh -o /root/mh.sh && bash /root/mh.sh
```

It does steps 1–4 below by itself: creates one new capped container (1.5 GB RAM + 1 GB swap by default; never touches others),
installs Forgejo with a private copy of the repo, the runner, the signing key and the gate,
and writes every password and key to `/root/moviehub-credentials.txt` inside the container. Log:
`/root/moviehub-bootstrap.log` on the host. Configure the local models and TV audit in step 6. Cloudflare and the feed switchover are only needed for deployment. The sections below explain each part.

## 1. Container (Proxmox)

One unprivileged Debian 12 container, capped so it can never starve Minecraft:

```sh
# On the Proxmox host. 110 = any free ID; adjust storage names to yours.
pveam update && pveam download local debian-12-standard_12.7-1_amd64.tar.zst   # [check] exact template name: pveam available
pct create 110 local:vztmpl/debian-12-standard_12.7-1_amd64.tar.zst \
  --hostname moviehub --cores 4 --memory 4096 --swap 512 \
  --rootfs local-lvm:32 --net0 name=eth0,bridge=vmbr0,ip=dhcp,ip6=auto \
  --unprivileged 1 --onboot 1
pct set 110 --cpuunits 50     # lower CPU priority than Minecraft (default 100)
pct start 110 && pct enter 110
```

Inside the container:

```sh
apt update && apt install -y git python3 python3-pip openjdk-17-jdk-headless ffmpeg curl openssl
pip install --break-system-packages requests==2.32.5 six==1.17.0
# Node 22 (Debian's is too old for the Live TV probe), from nodejs.org or NodeSource  [check]
adduser --system --group --home /srv/moviehub moviehub
mkdir -p /srv/moviehub/{feed/app,feed/scrapers,keys,health,tools}
curl -fL -o /srv/moviehub/tools/rhino-1.8.0.jar https://repo.maven.apache.org/maven2/org/mozilla/rhino/1.8.0/rhino-1.8.0.jar
echo "e7ff37ec00b4c19ea16f42b5b3a601616d559dbb76e65bc9d094bd6bda2a925d  /srv/moviehub/tools/rhino-1.8.0.jar" | sha256sum --check
chown -R moviehub: /srv/moviehub
```

## 2. Forgejo (your own GitHub) and its runner

1. Install Forgejo from <https://forgejo.org/docs/latest/admin/installation/> (single binary +
   systemd). Keep it on your home network only: do not route it through Cloudflare.
2. In Forgejo: **+ → New migration → GitHub**, paste `https://github.com/billyke2000s/moviehub`,
   and tick "This repository will be a mirror" off. Make it **private**.
3. Repository **Settings → Actions**: enable Actions.
4. Install `forgejo-runner` (<https://forgejo.org/docs/latest/admin/actions/>) as user `moviehub`,
   registered with the label `moviehub:host`, so jobs run directly in the container and can reach
   `/srv/moviehub` **[check]**:
   ```sh
   forgejo-runner register --no-interactive --instance http://localhost:3000 \
     --token <token from Site administration → Actions → Runners> --name moviehub --labels moviehub:host
   ```
5. Repository **Settings → Actions → Variables**: `MOVIEHUB_FORGEJO_URL` = `http://localhost:3000`.
   **Secrets**: `HEALTH_TOKEN` (a token from your user settings with repository and issue write
   access) and `NTFY_URL` (step 6).
6. Phone alerts: install the **ntfy** app, subscribe to a topic with a long random name
   (e.g. `moviehub-` plus four random words). `NTFY_URL` = `https://ntfy.sh/<that topic>`.
   Anyone who guesses the name can read it, so keep it long.
7. Clone the repo for the gate: `git clone http://localhost:3000/<you>/moviehub /srv/moviehub/repo`.

## 3. Signing key (do this once, then back it up)

The boxes only install scraper packages signed with this key. **Lose it and every box needs a
reinstall. Leak it and someone could push code to every box.**

```sh
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out /srv/moviehub/keys/signing.pem
chown moviehub: /srv/moviehub/keys/signing.pem && chmod 600 /srv/moviehub/keys/signing.pem
openssl pkey -in /srv/moviehub/keys/signing.pem -pubout -outform DER | base64 -w0; echo
```

Put the last line (the public key, safe to share) into
`android-tv-launcher/app/src/main/assets/providers/trust.json` as `"publicKey"` and commit it.
Copy `signing.pem` to a USB stick and keep it somewhere safe, off the server.

This same key also switches on the Live TV provider updater, which was built but had no key.

## 4. Feed key and the gate

```sh
openssl rand -hex 24      # the feed key; goes into the app build and the gate
cat > /etc/moviehub-gate.env <<EOF
FEED_DIR=/srv/moviehub/feed
FEED_KEY=<the key>
TRUST_CLOUDFLARE=1
EOF
chmod 600 /etc/moviehub-gate.env
cp /srv/moviehub/repo/server/gate/moviehub-gate.service /etc/systemd/system/
systemctl daemon-reload && systemctl enable --now moviehub-gate
```

- Public page: port **8080** (Cloudflare only). Code page: port **8081**, **home network only**.
  Open `http://<container IP>:8081` on your phone and use **Add to Home screen**.
- Feed layout: `feed/app/` (home.apk + update.json), `feed/scrapers/`, `feed/providers/`,
  `feed/experimental/`, `feed/scrapers-experimental/`.

## 5. Cloudflare

Use a **new domain on a separate Cloudflare account**, not linked to your other sites.

Easiest: a Cloudflare Tunnel (`cloudflared`) in the container, so no router ports open and your
home IP stays hidden: one public hostname, e.g. `tv.<domain>` → `http://localhost:8080` **[check]**.
Alternatively an AAAA record to the container's IPv6 with Cloudflare's proxy on, and only port 8080
allowed through your router's firewall.

Then:
- Downloader code: register `https://tv.<domain>/` at aftvnews.com/downloader-codes **[check]**.
- App feed address: `https://tv.<domain>/feed/` (used in step 7).

## 6. Daily audit, local models and TV playback

Sync this branch into the private Forgejo repository after review. Run **Actions → Source health**
to smoke-test it. A scheduled or manual run checks both film and Live TV sources. A film site
is considered broken after two failed runs, with two test titles in each run.

Install Ollama on the machine serving the models and download the vision model:

```sh
ollama pull qwen2.5vl:3b
```

Set `MOVIEHUB_OLLAMA_URL` to the Ollama base URL reachable from Forgejo. Use a private
network or tunnel. The default is `http://127.0.0.1:11434`. Set
`MOVIEHUB_OLLAMA_VISION_MODEL` to override the vision model.

A separate systemd timer picks up the latest audit for repairs. It lets the Forgejo
probe, dashboard and playback steps finish while a CPU-backed model is still working.
The worker uses the reviewed checkout at `/srv/moviehub/repo`, which must match the
commit the Forgejo audit used. New installs set up the units through bootstrap.
For an existing setup, install them as root after updating that checkout:

```sh
install -d -o moviehub -g moviehub /srv/moviehub/health
cp /srv/moviehub/repo/server/health/moviehub-repair.service /srv/moviehub/repo/server/health/moviehub-repair.timer /etc/systemd/system/
systemctl daemon-reload
systemctl enable --now moviehub-repair.timer
```

The repair worker reads `/etc/moviehub-repair.env`. Set `OLLAMA_URL` (defaults to
`http://127.0.0.1:11434`) and `OLLAMA_MODEL` when the trained repair model is ready.
Use `OLLAMA_REPAIR_TIMEOUT_SECONDS` to change the six-hour request timeout and
`OLLAMA_REPAIR_CONTEXT` to change the context size. Ollama runs repair requests on the CPU using system RAM. Repair attempts run one at a time.
A pending, timed-out or completed repair remains a separate dashboard status from
verified playback.

The [repair training guide](health/training/README.md) covers labelled incidents, local
fine-tuning and held-out evaluation.

Create `/srv/moviehub/health/repair.json` as the `moviehub` user. Start with `{}` and add
entries for integrations you are authorized to maintain. Each key is an exact source ID
from the dashboard and each value has a `file` (one tracked adapter path) and `evidence`
(short, redacted notes about the concrete parser or documented API change). The model gets
only that file and those notes. It can propose exact code edits, which the runner validates
as a patch and saves in `/srv/moviehub/health/candidates/`. Unsupported sources remain in
manual triage. Review the patch in a separate checkout before applying, building or publishing it.

The dashboard is `/srv/moviehub/health/dashboard/index.html`. It can be served over a local
SSH forward by running this as the `moviehub` user inside the container:

```sh
python3 -m http.server 8090 --bind 127.0.0.1 --directory /srv/moviehub/health/dashboard
```

For the daily server playback check, install the Android toolchain from
[Development](../DEVELOPMENT.md) on the Forgejo runner. Use a Linux x86-64 host or VM with
working KVM acceleration. The default 1.5 GB bootstrap container is sized for the probes.
If it cannot access `/dev/kvm` or has limited memory, put the Forgejo runner and playback
tools in a Linux VM with KVM available and enough memory for Gradle and the emulator.

Install the Android emulator and platform tools alongside the build SDK and NDK. Run as the
runner user so it can access the virtual device configuration:

```sh
sdkmanager 'emulator' 'platform-tools' 'system-images;android-28;default;x86_64'
avdmanager create avd --name moviehub-audit --package 'system-images;android-28;default;x86_64' --device tv_1080p
emulator -accel-check
```

Ensure `emulator`, `adb` and `gradle` are on that user's PATH. Set Forgejo's
`MOVIEHUB_AUDIT_PROVIDER` to the exact authorized VOD provider ID without `vod:`, and
`MOVIEHUB_AUDIT_TMDB` to a supported title ID. Use a sample you are authorized to play.
The built-in Night of the Living Dead test uses ID `10331`.

The audit starts the named virtual device locally on port 5560, installs the x86-64 MovieHub
Audit APK and stops the emulator after the run. The server captures the virtual display.
The vision model gets three frames and the verdict also requires the playhead to advance
through a 30-second window. The server keeps its existing decoder, runtime, audio and
midpoint checks. Screenshots and emulator logs stay private under
`/srv/moviehub/health/playback/`. Set a retention period or clear old runs as needed.

To check a proposed VOD fix, review, apply and commit it to a disposable test branch, then run
the verifier from its clean checkout on the runner. Set `OLLAMA_URL` if Ollama is on
another LAN host:

```sh
python3 server/health/verify_vod.py "$PROVIDER" 10331 /path/to/new-evidence-directory
```

Read `result.json` and inspect the JPEGs with the tested revision in view. The scheduled
playback check tests the reviewed branch. Live TV currently has server probe evidence only.

## 7. Switch the boxes over (tomorrow)

1. In **GitHub** repository secrets set `MOVIEHUB_FEED_URL` = `https://tv.<domain>/feed/` and
   `MOVIEHUB_FEED_KEY` = the feed key. Set the same two as Forgejo secrets for later releases.
2. Publish the next release through GitHub as usual. That APK checks your server first and GitHub
   second, and has the signing key from step 3.
3. Copy the release's `home.apk` and `update.json` into `/srv/moviehub/feed/app/`.
4. Run **Actions → Publish scrapers** and **Actions → Publish Live TV providers** once in Forgejo,
   to put the first packages in the feed.
5. Wait about a week, until every box has updated (check the MovieHub version on each one).
   Then make the GitHub repo private or delete it. Boxes that missed the update would need a
   reinstall through the gate.

## Day to day

Open the dashboard for the latest server probe and TV playback results. For a repeated
failure, review the candidate patch when one is available and test it on the server.
Keep the existing reviewed and signed publication process for sending changes to other boxes.

## Files

| File | What it is |
| --- | --- |
| `server/gate/gate.py` | Install codes, one-time APK links, keyed update feed |
| `server/health/check_sources.py` | Runs the probes, opens/closes issues, sends phone alerts |
| `server/health/auto_fix.py` | Requests scoped edits from Ollama and writes a local candidate patch |
| `server/tools/build-scrapers.py` | Builds and signs a scraper package (refuses the wrong key) |
| `server/health/verify_vod.py` | Builds and checks a reviewed VOD revision in a server-hosted MovieHub instance |
| `server/health/dashboard.py` | Renders the latest probe and playback summaries |
| `.forgejo/workflows/*.yml` | Schedules the daily source audit and runs the existing signed publishers |
