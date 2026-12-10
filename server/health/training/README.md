# MovieHub repair model

A useful training row records one incident on an authorized integration, its redacted
evidence, the original adapter and the exact approved edits. Use an independently verified
repair and keep a reference to its playback or fixture result. Include real examples of
denied access, rate limits, outages and failures without enough evidence. Those cases use
empty edits. Keep signed links, credentials, access tokens and raw media out of the data.

## Prepare and train

Use [fixtures.jsonl](fixtures.jsonl) to see the input shape or smoke-test the exporter.
The nine cases are synthetic. Collect reviewed incidents before using the model for repairs.
Keep related incidents and integrations that share the same parser in a single provider group.
Assign groups to train or held-out before generating the split.

```sh
python3 server/health/training/repair_data.py /private/incidents.jsonl /private/repair-dataset
```

Install CUDA-enabled PyTorch and the pinned training dependencies in a Python environment
on the GPU machine. Set the base model explicitly to an instruction-tuned model you can
serve locally. The trainer uses 4-bit weights and a LoRA adapter, and rejects examples
that would exceed its token budget.

```sh
python -m pip install -r server/health/training/requirements.txt
python server/health/training/train.py "$BASE_MODEL" /private/repair-dataset/train.jsonl /private/repair-adapter
```

The output is a PEFT adapter for that exact base model. Merge it into the same base using
PEFT and export in an Ollama-supported format. For GGUF deployment, convert the merged
weights with llama.cpp and import the GGUF in Ollama under a distinct name such as
`moviehub-repair`. See [Ollama's model import guide](https://docs.ollama.com/import).

## Score and verify

```sh
python3 server/health/training/evaluate.py /private/repair-dataset/heldout.jsonl moviehub-repair
```

The offline evaluation counts reference patch matches, invalid patches and appropriate
declines. Different patches can still be valid and are sent for review. For cases with an
approved alternative patch, use [the server playback verifier](../../README.md#6-daily-audit-local-models-and-tv-playback)
to record whether playback actually recovers. Set `OLLAMA_MODEL` in the repair worker’s environment once the tested model meets
the acceptance criteria for your integrations.
