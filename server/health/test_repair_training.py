import copy
import json
import unittest
from pathlib import Path
from training.evaluate import score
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

if __name__ == '__main__':
    unittest.main()
