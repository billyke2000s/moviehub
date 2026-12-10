#!/usr/bin/env bash
set -euo pipefail
shard=${1:?Audit shard required}
shards=${2:?Audit shard count required}
providers=${3:-}
media=${4:-movies}
source_names=${5:-}
series=false
if [ "$media" = series ]; then
    series=true
elif [ "$media" != movies ]; then
    echo 'Media must be movies or series' >&2
    exit 1
fi
package=local.tv.home
gradle_args=()
if [ "${VOD_VISUAL_AUDIT:-}" = 1 ]; then
    [ "${ANDROID_SERIAL:-}" = emulator-5560 ] || { echo 'The visual audit requires the server emulator'; exit 2; }
    : "${VOD_AUDIT_TMDB:?Choose an existing audit title by TMDB id}"
    : "${providers:?Select one provider}"
    [[ "$providers" != *,* ]] || { echo 'Select one provider'; exit 2; }
    qemu=$(adb shell getprop ro.kernel.qemu | tr -d '\r')
    [ "$qemu" = 1 ] || { echo 'The visual audit requires the server emulator'; exit 2; }
    avd=$(adb emu avd name | tr -d '\r')
    [ "${avd%%$'\n'*}" = moviehub-audit ] || { echo 'Unexpected Android virtual device'; exit 2; }
    package=local.tv.home.audit
    gradle_args+=(-PplaybackAudit -PmoviehubAbi=x86_64)
fi
gradle -p android-tv-launcher --no-daemon "${gradle_args[@]}" assembleDebug assembleDebugAndroidTest
# connectedDebugAndroidTest uninstalls the app, destroying its private report before collection.
# Install and invoke instrumentation explicitly, then validate the report before declaring success.
adb install -r android-tv-launcher/app/build/outputs/apk/debug/app-debug.apk
adb install -r android-tv-launcher/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
audit_args=()
if [ "$package" = local.tv.home.audit ]; then
    audit_args+=(-e vodVisualAudit true -e vodAuditTmdb "$VOD_AUDIT_TMDB")
fi
if [ -n "$providers" ]; then audit_args+=(-e vodProviders "$providers"); fi
if [ -n "$source_names" ]; then audit_args+=(-e vodSourceNames "$source_names"); fi
if [ -n "${VOD_CINESTREAM_BACKENDS:-}" ]; then
    audit_args+=(-e vodCineStreamAllBackends true -e vodCineStreamBackends "$VOD_CINESTREAM_BACKENDS")
fi
instrumentation=(am instrument -w -r \
  -e class local.tv.home.FreeVodLiveAuditTest \
  -e vodLiveAudit true -e vodShard "$shard" -e vodShards "$shards" \
  -e vodSeries "$series" \
  "${audit_args[@]}" \
  "$package.test/local.tv.home.MovieHubTestRunner")
# adb joins separate arguments into a remote shell command. Quote on that remote
# boundary too, otherwise a source such as "Vidy Vegas" becomes a runner argument.
remote_command=$(python3 -c 'import shlex, sys; print(shlex.join(sys.argv[1:]))' "${instrumentation[@]}")
# Reset the dedicated audit app so it uses the bundled source code from this build.
if [ "$package" = local.tv.home.audit ]; then
    clear_result=$(adb shell pm clear "$package" | tr -d '\r')
    [ "$clear_result" = Success ] || { echo 'Could not reset the audit app'; exit 1; }
fi
adb shell "$remote_command"
report=${VOD_AUDIT_REPORT:-vod-live-audit.jsonl}
adb exec-out run-as "$package" cat files/vod-live-audit.jsonl > "$report"
python3 - "$shard" "$shards" "$report" <<'PY'
import json, pathlib, sys
rows = [json.loads(line) for line in pathlib.Path(sys.argv[3]).read_text().splitlines()]
if not rows or rows[-1] != dict(kind='finished', shard=int(sys.argv[1]), shards=int(sys.argv[2])):
    raise SystemExit('Incomplete audit: missing final shard marker')
for row in rows:
    print(json.dumps(row))
PY
