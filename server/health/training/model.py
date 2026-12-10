"""MovieHub's pinned repair checkpoint and text-only completion encoding."""
BASE_MODEL = 'Qwen/Qwen3.6-27B'
BASE_REVISION = '1cda14dd71a3f47115850eb790f416f165da1cb5'
LORA_TARGETS = r'.*language_model\.layers\.\d+\.(?:self_attn\.(?:q|k|v|o)_proj|mlp\.(?:gate|up|down)_proj)'


def encode(case, tokenizer, max_length):
    prompt = tokenizer.apply_chat_template(case['prompt'], tokenize=False,
                                           add_generation_prompt=True, enable_thinking=False)
    context = tokenizer(prompt, add_special_tokens=False)['input_ids']
    answer = tokenizer(case['completion'][0]['content'], add_special_tokens=False)['input_ids']
    completion = [*answer, tokenizer.eos_token_id]
    if len(context) + len(completion) > max_length:
        raise ValueError(f'{case["incident"]} exceeds the {max_length}-token budget')
    return {
        'input_ids': context + completion,
        'attention_mask': [1] * (len(context) + len(completion)),
        'labels': [-100] * len(context) + completion,
    }
