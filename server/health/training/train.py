"""Train a local 4-bit LoRA adapter on the reviewed MovieHub repair split."""
import argparse
from pathlib import Path

from repair_data import read_jsonl


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('base_model', help='Local directory or Hugging Face instruct-model ID')
    parser.add_argument('train', type=Path, help='train.jsonl from repair_data.py')
    parser.add_argument('output', type=Path, help='Directory for the trained adapter')
    parser.add_argument('--max-length', type=int, default=2048)
    args = parser.parse_args()
    if args.output.exists():
        parser.error('Choose a new output directory')

    import torch
    from datasets import Dataset
    from peft import LoraConfig, prepare_model_for_kbit_training
    from transformers import AutoModelForCausalLM, AutoTokenizer, BitsAndBytesConfig
    from trl import SFTConfig, SFTTrainer

    if not torch.cuda.is_available():
        parser.error('This training entry point needs a CUDA GPU')
    rows = read_jsonl(args.train)
    if not rows:
        parser.error('No training cases')
    tokenizer = AutoTokenizer.from_pretrained(args.base_model)
    if tokenizer.pad_token_id is None:
        tokenizer.pad_token = tokenizer.eos_token
    for row in rows:
        tokens = tokenizer.apply_chat_template(row['prompt'] + row['completion'], tokenize=True)
        if isinstance(tokens, dict):
            tokens = tokens['input_ids']
        if len(tokens) > args.max_length:
            parser.error(f'{row["incident"]} exceeds --max-length. Reduce the case or adjust the token budget.')

    dtype = torch.bfloat16 if torch.cuda.is_bf16_supported() else torch.float16
    model = AutoModelForCausalLM.from_pretrained(
        args.base_model, dtype=dtype, device_map={'': 0},
        quantization_config=BitsAndBytesConfig(
            load_in_4bit=True, bnb_4bit_quant_type='nf4',
            bnb_4bit_use_double_quant=True, bnb_4bit_compute_dtype=dtype,
        ),
    )
    model = prepare_model_for_kbit_training(model)
    trainer = SFTTrainer(
        model=model, processing_class=tokenizer,
        train_dataset=Dataset.from_list([{k: row[k] for k in ('prompt', 'completion')} for row in rows]),
        peft_config=LoraConfig(r=8, lora_alpha=16, target_modules='all-linear', task_type='CAUSAL_LM'),
        args=SFTConfig(
            output_dir=str(args.output), max_length=args.max_length, completion_only_loss=True,
            per_device_train_batch_size=1, gradient_accumulation_steps=8, num_train_epochs=2,
            learning_rate=1e-4, bf16=dtype == torch.bfloat16, fp16=dtype == torch.float16,
            gradient_checkpointing=True, optim='paged_adamw_8bit', report_to='none',
        ),
    )
    trainer.train()
    trainer.save_model(str(args.output))
    tokenizer.save_pretrained(str(args.output))


if __name__ == '__main__':
    main()
