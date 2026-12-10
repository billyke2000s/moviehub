"""Generate redacted training cases from checked-in MovieHub regression tests."""
import argparse
import json
from pathlib import Path

if __package__:
    from .repair_data import read_jsonl
else:
    from repair_data import read_jsonl

from check_sources import ROOT, atomic_write

PYTHON = Path('android-tv-launcher/app/src/main/python')
TESTS = 'android-tv-launcher/tests/'


def regression_cases():
    """Reconstruct a faulty excerpt by reversing one bounded, covered change."""
    cases = [
        ('train', 'vod:native:primewire', 'primewire', 'moviehub_native/primewire.py',
         'def matching_title(', 'class PlayerLinks', "str(year)", "'2025'",
         'A 2026 result must be accepted for the same title and supplied year. A 2025 request and a '
         'different title must be rejected. Preserve the check that scripts do not count as visible text.',
         'test_primewire.py::PrimeWireTests::test_visible_title_and_year_must_match_before_discovery'),
        ('train', 'vod:native:rive', 'rive', 'moviehub_native/rive.py',
         'def positive(', 'class source', 'text.isdigit() and int(text) > 0', 'text.isdigit()',
         'A zero catalogue ID is invalid. Positive numeric IDs must still be accepted, while negative '
         'values and strings containing URL parameters are invalid.',
         'test_fmhy_rive.py::RiveTests::test_numeric_movie_and_exact_episode_identity'),
        ('heldout', 'vod:scrubs:rarefilmm_com', 'rarefilmm', 'moviehub_scrubs/providers/rarefilmm_com.py',
         '    def movie(', '    def sources(', "'entry-title-primary'", "'entry-subtitle'",
         'The fixture shows a primary span containing Film (2020) and a subtitle span containing '
         "an alternate name. Match the primary title and year. Keep the fallback for results without "
         "a primary label.",
         'test_current_vod_sites.py::CurrentSiteTests::test_rarefilmm_matches_primary_title_without_subtitle_markup'),
    ]
    for split, source, family, name, start, end, fixed, broken, evidence, verified in cases:
        file = PYTHON / name
        code = (ROOT / file).read_text()
        excerpt = code[code.index(start):code.index(end, code.index(start))]
        if excerpt.count(fixed) != 1:
            raise ValueError(f'{file}: update the regression fixture after the adapter change')
        yield {
            'incident': f'repo-regression-{family}', 'split': split, 'provider_group': family,
            'provider': source, 'outcome': 'parser_change', 'evidence': evidence,
            'file': file.as_posix(), 'code': excerpt.replace(fixed, broken, 1),
            'verified': TESTS + verified, 'origin': 'repo_regression',
            'edits': [{'old': broken, 'new': fixed}],
        }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    if args.output.exists():
        parser.error('Choose a new output file')
    synthetic = read_jsonl(Path(__file__).with_name('fixtures.jsonl'))
    for row in synthetic:
        row['origin'] = 'synthetic'
    rows = [*synthetic, *regression_cases()]
    atomic_write(args.output, ''.join(json.dumps(row) + '\n' for row in rows))
    print(f'Wrote {len(rows)} starting cases including {len(rows) - len(synthetic)} repo regressions.')


if __name__ == '__main__':
    main()
