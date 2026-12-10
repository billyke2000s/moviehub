# MovieHub repair model

A useful training row records one incident on an authorized integration, its redacted
evidence, the original adapter and the exact approved edits. Use an independently verified
repair and keep a reference to its playback or fixture result. Include real examples of
denied access, rate limits, outages and failures without enough evidence. Those cases use
empty edits. Keep signed links, credentials, access tokens and raw media out of the data.

## Prepare and train

The base checkpoint is `Qwen/Qwen3.6-27B` at the revision pinned in `model.py`. The
LoRA targets the language layers. The trainer excludes prompts from the training loss.

Generate the starter dataset with these commands. It includes nine synthetic cases and
three reconstructed regressions based on checked-in MovieHub tests. Use this dataset
to test the pipeline. Collect reviewed incident data from authorized integrations and keep
providers that share a parser together when assigning train and held-out groups.

```sh
python3 server/health/training/repo_cases.py ./repair-incidents.jsonl
python3 server/health/training/repair_data.py ./repair-incidents.jsonl ./repair-dataset
```

Install CUDA-enabled PyTorch and the pinned dependencies on the GPU machine. The
preflight uses the real tokenizer and checks the context limit without loading weights.

```sh
python -m pip install -r server/health/training/requirements.txt
python server/health/training/train.py ./repair-dataset/train.jsonl ./repair-adapter --preflight
python server/health/training/train.py ./repair-dataset/train.jsonl ./repair-adapter
```

The completed build records the base revision and training file hash in `build.json`.
The merge step needs a host that can load the full BF16 checkpoint and store both
the base and merged weights. It can run on CPU. Use a llama.cpp build with Qwen3.5
architecture support to convert the result and quantize it for the RAM-backed worker.

```sh
python server/health/training/export.py ./repair-adapter ./repair-merged
python "$LLAMA_CPP/convert_hf_to_gguf.py" ./repair-merged --outtype bf16 --outfile ./repair-bf16.gguf
llama-quantize ./repair-bf16.gguf ./moviehub-repair-q4_k_m.gguf Q4_K_M
printf 'FROM ./moviehub-repair-q4_k_m.gguf\n' > Modelfile
ollama create moviehub-repair -f Modelfile
```

See [Ollama's model import guide](https://docs.ollama.com/import).

## Score and verify

```sh
python3 server/health/training/evaluate.py /private/repair-dataset/heldout.jsonl moviehub-repair
```

The offline evaluation counts reference patch matches, invalid patches and appropriate
declines. Different patches can still be valid and are sent for review. For cases with an
approved alternative patch, use [the server playback verifier](../../README.md#6-daily-audit-local-models-and-tv-playback)
to record whether playback actually recovers. Set `OLLAMA_MODEL` in the repair worker’s environment once the tested model meets
the acceptance criteria for your integrations.
