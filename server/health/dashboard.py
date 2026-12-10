#!/usr/bin/env python3
"""Render the latest Home Server audit as a static dashboard."""
import html
import json
import sys
from pathlib import Path

from check_sources import atomic_write


def render(report, playback=None):
    escape = html.escape
    repairs = report.get('repairs', {})
    rows = '\n'.join(
        '<tr>' + ''.join('<td>' + escape(value) + '</td>' for value in
                         (row['id'], row['status'], repairs.get(row['id'], ''))) + '</tr>'
        for row in report['sources']
    )
    playback_html = '<p>No server playback result has been recorded.</p>'
    if playback:
        details = ' · '.join(escape(playback[key]) for key in
                             ('status', 'provider', 'tmdb', 'checkedAt', 'revision'))
        playback_html = f'<p>{details}</p><p>Evidence <code>{escape(playback["evidenceDirectory"])}</code></p>'
    return f"""<!doctype html>
<html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<title>MovieHub source health</title>
<style>
body {{ font: 16px system-ui; margin: 2rem auto; padding: 0 1rem; max-width: 64rem; color: #e2ecf4;
    background: #141b23 }}
table {{ border-collapse: collapse; width: 100%; overflow-wrap: anywhere }}
td, th {{ text-align: left; vertical-align: top; border-bottom: 1px solid #455464; padding: .7rem }}
</style>
<h1>MovieHub source health</h1>
<p>Last audit <time>{escape(report['checkedAt'])}</time></p>
<p>The scheduled probes check source availability. The playback section reports what MovieHub actually rendered.</p>
<table><thead><tr><th>Source</th><th>Probe result</th><th>Repair</th></tr></thead>
<tbody>{rows}</tbody></table>
<h2>Server playback</h2>
{playback_html}
</html>
"""


def refresh(report_path):
    if not report_path.is_file():
        return
    report = json.loads(report_path.read_text())
    repairs_path = report_path.with_name('repairs.json')
    if repairs_path.is_file():
        repair_status = json.loads(repairs_path.read_text())
        if repair_status['audit'] == report['checkedAt']:
            report['repairs'] = repair_status['repairs']
    playback_path = report_path.with_name('playback.json')
    playback = json.loads(playback_path.read_text()) if playback_path.is_file() else None
    atomic_write(report_path.with_name('index.html'), render(report, playback))


if __name__ == '__main__':
    refresh(Path(sys.argv[1]))
