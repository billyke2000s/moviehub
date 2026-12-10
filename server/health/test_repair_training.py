import copy
import json
import unittest
from pathlib import Path
from training.evaluate import score
from training.model import encode
from training.repo_cases import regression_cases
from training.repair_data import prepare, read_jsonl


class TrainingDataTests(unittest.TestCase):
    def setUp(self):
        self.rows = read_jsonl(Path(__file__).parent / 'training/fixtures.jsonl')

    def test_heldout_references_and_declines_score_independently(self):
        splits = prepare(self.rows)
        scores = []
        for row in splits['heldout']:
            scores.append(score(row, json.loads(row['completion'][0]['content'])))
        self.assertEqual(scores.count('reference_match'), 2)
        self.assertEqual(scores.count('correct_decline'), 2)

    def test_leaking_provider_family_in_heldout_is_rejected(self):
        rows = copy.deepcopy(self.rows)
        rows[-1]['provider_group'] = rows[0]['provider_group']
        with self.assertRaisesRegex(ValueError, 'crosses train'):
            prepare(rows)

    def test_access_denial_cannot_be_labelled_an_edit(self):
        rows = copy.deepcopy(self.rows)
        rows[0]['outcome'] = 'access_denied'
        with self.assertRaisesRegex(ValueError, 'contradict'):
            prepare(rows)

class ModelBuildTests(unittest.TestCase):
    def test_labels_train_only_on_response_and_eos(self):
        class Tokenizer:
            eos_token_id = 99

            def apply_chat_template(self, prompt, **kwargs):
                return 'prompt'

            def __call__(self, value, **kwargs):
                return {'input_ids': [1, 2] if value == 'prompt' else [3, 4]}

        row = {'incident': 'fixture', 'prompt': [], 'completion': [{'content': 'response'}]}
        encoded = encode(row, Tokenizer(), 5)
        self.assertEqual(encoded['input_ids'], [1, 2, 3, 4, 99])
        self.assertEqual(encoded['labels'], [-100, -100, 3, 4, 99])
        with self.assertRaisesRegex(ValueError, 'fixture exceeds'):
            encode(row, Tokenizer(), 4)

    def test_repo_regressions_have_a_reference_patch(self):
        rows = read_jsonl(Path(__file__).parent / 'training/fixtures.jsonl')
        regressions = list(regression_cases())
        self.assertEqual(len(regressions), 3)
        splits = prepare([*rows, *regressions])
        for row in [*splits['train'], *splits['heldout']]:
            if row['incident'].startswith('repo-regression-'):
                self.assertEqual(score(row, json.loads(row['completion'][0]['content'])), 'reference_match')


if __name__ == '__main__':
    unittest.main()
