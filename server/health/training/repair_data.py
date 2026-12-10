"""Validate labelled adapter incidents and export train and held-out prompts."""
import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from auto_fix import MAX_FILE, SOURCE_ID, make_patch, repair_messages
from check_sources import atomic_write

OUTCOMES = {'parser_change', 'documented_api_change', 'access_denied', 'rate_limited',
            'upstream_outage', 'insufficient_evidence'}
FIXABLE = {'parser_change', 'documented_api_change'}


def prepare(rows):
    splits = {'train': [], 'heldout': []}
    providers = {}
    incidents = set()
    for row in rows:
        split, source, outcome = row['split'], row['provider'], row['outcome']
        if split not in splits or outcome not in OUTCOMES or not SOURCE_ID.fullmatch(source):
            raise ValueError('Invalid split, source or incident outcome')
        incident = row['incident']
        if not incident or incident in incidents:
            raise ValueError(f'Duplicate or empty incident ID: {incident!r}')
        incidents.add(incident)
        provider_group = row['provider_group']
        if not provider_group or providers.setdefault(provider_group, split) != split:
            raise ValueError(f'Provider group crosses train and held-out splits: {provider_group!r}')
        if providers.setdefault(source, split) != split:
            raise ValueError(f'Source crosses train and held-out splits: {source!r}')
        evidence, code = row['evidence'], row['code']
        if not evidence.strip() or len(evidence) > 3000 or not code.endswith('\n') or len(code.encode()) > MAX_FILE:
            raise ValueError(f'Invalid evidence or code size for {incident}')
        response = {'edits': row['edits']}
        changed = make_patch(row['file'], code, response)
        if bool(changed) != (outcome in FIXABLE):
            raise ValueError(f'Edits contradict the incident outcome: {incident}')
        if changed and not row.get('verified'):
            raise ValueError(f'Missing repair verification reference: {incident}')
        splits[split].append({
            'incident': incident,
            'outcome': outcome,
            'prompt': repair_messages(source, row['file'], evidence, code),
            'completion': [{'role': 'assistant', 'content': json.dumps(response)}],
        })
    for split, examples in splits.items():
        if not examples or {case['outcome'] in FIXABLE for case in examples} != {False, True}:
            raise ValueError(f'{split} requires both repairs and cases that call for no edit')
    return splits


def read_jsonl(path):
    return [json.loads(line) for line in path.read_text(encoding='utf-8').splitlines() if line.strip()]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('incidents', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    splits = prepare(read_jsonl(args.incidents))
    args.output.mkdir(parents=True)
    for split, rows in splits.items():
        atomic_write(args.output / (split + '.jsonl'), ''.join(json.dumps(row) + '\n' for row in rows))
        print(f'{split}: {len(rows)} incidents')


if __name__ == '__main__':
    main()
