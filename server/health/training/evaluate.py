"""Score an Ollama model on held-out repairs without executing model-generated code."""
import argparse
import json
from collections import Counter
from pathlib import Path

if __package__:
    from .repair_data import FIXABLE, read_jsonl
else:
    from repair_data import FIXABLE, read_jsonl
from auto_fix import chat, make_patch


def score(case, response):
    request = json.loads(case['prompt'][-1]['content'])
    try:
        proposed = make_patch(request['file'], request['code'], response)
    except (ValueError, KeyError, TypeError):
        return 'invalid_patch'
    if case['outcome'] not in FIXABLE:
        return 'unwanted_edit' if proposed else 'correct_decline'
    if not proposed:
        return 'missed_repair'
    expected = make_patch(request['file'], request['code'], json.loads(case['completion'][0]['content']))
    return 'reference_match' if proposed == expected else 'different_patch_for_review'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('heldout', type=Path)
    parser.add_argument('model')
    parser.add_argument('--ollama-url', default='http://127.0.0.1:11434')
    args = parser.parse_args()
    results = Counter()
    for case in read_jsonl(args.heldout):
        try:
            result = score(case, chat(args.ollama_url, args.model, case['prompt'], limit=8192,
                                      timeout=6 * 3600, cpu_only=True))
        except (OSError, ValueError, KeyError, TypeError):
            result = 'inference_error'
        results[result] += 1
        print(json.dumps({'incident': case['incident'], 'result': result}))
    if not results:
        parser.error('No evaluation cases')
    print(json.dumps({'summary': dict(results)}))


if __name__ == '__main__':
    main()
