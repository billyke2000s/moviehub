"""Fine-tune Qwen3.6-27B locally with 4-bit weights and completion-only LoRA."""
import argparse
import hashlib
import json
from pathlib import Path

from model import BASE_MODEL, BASE_REVISION, LORA_TARGETS, encode
from repair_data import read_jsonl


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('train', type=Path, help='train.jsonl from repair_data.py')
    parser.add_argument('output', type=Path, help='New directory for the trained adapter')
    parser.add_argument('--max-length', type=int, default=4096)
    parser.add_argument('--preflight', action='store_true', help='Tokenize examples without loading model weights')
    args = parser.parse_args()
    if args.output.exists() and not args.preflight:
        parser.error('Choose a new output directory')
    rows = read_jsonl(args.train)
    if not rows:
        parser.error('No training cases')

    import torch
    from transformers import AutoTokenizer

    if not args.preflight and not torch.cuda.is_available():
        parser.error('Qwen3.6-27B training needs CUDA. No GPU is available in this process.')
    tokenizer = AutoTokenizer.from_pretrained(BASE_MODEL, revision=BASE_REVISION)
    if tokenizer.pad_token_id is None:
        tokenizer.pad_token = tokenizer.eos_token
    try:
        encoded = [encode(row, tokenizer, args.max_length) for row in rows]
    except ValueError as error:
        parser.error(str(error))
    if args.preflight:
        print(f'{len(rows)} examples fit {BASE_MODEL} with a {args.max_length}-token budget.')
        return

    from datasets import Dataset
    from peft import LoraConfig, get_peft_model, prepare_model_for_kbit_training
    from transformers import (AutoModelForImageTextToText, BitsAndBytesConfig,
                              DataCollatorForSeq2Seq, Trainer, TrainingArguments)

    dtype = torch.bfloat16 if torch.cuda.is_bf16_supported() else torch.float16
    base = AutoModelForImageTextToText.from_pretrained(
        BASE_MODEL, revision=BASE_REVISION, dtype=dtype, device_map={'': 0},
        quantization_config=BitsAndBytesConfig(
            load_in_4bit=True, bnb_4bit_quant_type='nf4',
            bnb_4bit_use_double_quant=True, bnb_4bit_compute_dtype=dtype,
        ),
    )
    base.config.use_cache = False
    base.config.text_config.use_cache = False
    base = prepare_model_for_kbit_training(base, gradient_checkpointing_kwargs={'use_reentrant': False})
    model = get_peft_model(base, LoraConfig(r=8, lora_alpha=16, target_modules=LORA_TARGETS,
                                           task_type='CAUSAL_LM'))
    model.print_trainable_parameters()
    trainer = Trainer(
        model=model,
        processing_class=tokenizer,
        train_dataset=Dataset.from_list(encoded),
        data_collator=DataCollatorForSeq2Seq(tokenizer, pad_to_multiple_of=8),
        args=TrainingArguments(
            output_dir=str(args.output), per_device_train_batch_size=1, gradient_accumulation_steps=8,
            num_train_epochs=2, learning_rate=1e-4, bf16=dtype == torch.bfloat16,
            fp16=dtype == torch.float16, gradient_checkpointing=True,
            gradient_checkpointing_kwargs={'use_reentrant': False},
            optim='paged_adamw_8bit', report_to='none',
        ),
    )
    trainer.train()
    trainer.save_model(str(args.output))
    tokenizer.save_pretrained(str(args.output))
    (args.output / 'build.json').write_text(json.dumps({
        'base': BASE_MODEL, 'revision': BASE_REVISION, 'cases': len(rows),
        'training_sha256': hashlib.sha256(args.train.read_bytes()).hexdigest(),
    }, indent=2) + '\n')


if __name__ == '__main__':
    main()
