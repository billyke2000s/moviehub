"""Merge a completed MovieHub LoRA build into its pinned base for GGUF conversion."""
import argparse
import json
from pathlib import Path

from model import BASE_MODEL, BASE_REVISION


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('adapter', type=Path)
    parser.add_argument('output', type=Path, help='New directory for merged weights')
    args = parser.parse_args()
    if args.output.exists():
        parser.error('Choose a new output directory')
    metadata = json.loads((args.adapter / 'build.json').read_text())
    if (metadata['base'], metadata['revision']) != (BASE_MODEL, BASE_REVISION):
        parser.error('The adapter was built against a different checkpoint')
    if not (args.adapter / 'adapter_model.safetensors').is_file():
        parser.error('No completed adapter weights were found')

    import torch
    from peft import PeftModel
    from transformers import AutoModelForImageTextToText, AutoTokenizer

    base = AutoModelForImageTextToText.from_pretrained(
        BASE_MODEL, revision=BASE_REVISION, dtype=torch.bfloat16, device_map={'': 'cpu'},
    )
    merged = PeftModel.from_pretrained(base, args.adapter).merge_and_unload(safe_merge=True)
    merged.save_pretrained(args.output, max_shard_size='4GB')
    AutoTokenizer.from_pretrained(BASE_MODEL, revision=BASE_REVISION).save_pretrained(args.output)
    (args.output / 'build.json').write_text(json.dumps(metadata, indent=2) + '\n')


if __name__ == '__main__':
    main()
