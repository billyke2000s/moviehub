#!/usr/bin/env python3
"""Render the latest Home Server audit as a static dashboard."""
import html
import json
import sys
from pathlib import Path

from check_sources import atomic_write


def render(report, device=None):
    escape = html.escape
    repairs = report.get('repairs', {})
    rows = '\n'.join(
        '<tr>' + ''.join('<td>' + escape(value) + '</td>' for value in
                         (row['id'], row['status'], repairs.get(row['id'], ''))) + '</tr>'
        for row in report['sources']
    )
    device_html = '<p>No device result has been recorded.</p>'
    if device:
        details = ' · '.join(escape(device[key]) for key in
                             ('status', 'provider', 'tmdb', 'checkedAt', 'revision'))
        device_html = f'<p>{details}</p><p>Evidence <code>{escape(device["evidenceDirectory"])}</code></p>'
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
<p>These are server probes. TV playback evidence is recorded by the separate device test.</p>
<table><thead><tr><th>Source</th><th>Probe result</th><th>Repair</th></tr></thead>
<tbody>{rows}</tbody></table>
<h2>TV playback</h2>
{device_html}
</html>
"""


if __name__ == '__main__':
    report_path = Path(sys.argv[1])
    device_path = report_path.with_name('device.json')
    device = json.loads(device_path.read_text()) if device_path.is_file() else None
    atomic_write(report_path.with_name('index.html'), render(json.loads(report_path.read_text()), device))
