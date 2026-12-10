import json
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import auto_fix
import check_sources as health
import dashboard
import verify_vod


class RepairTests(unittest.TestCase):
    def test_model_edits_make_a_patch_that_only_touches_the_selected_file(self):
        source = 'first\nunique\nlast\n'
        patch = auto_fix.make_patch('adapter.py', source, {
            'edits': [{'old': 'unique', 'new': 'replacement'}],
        })
        with tempfile.TemporaryDirectory() as directory:
            adapter = Path(directory) / 'adapter.py'
            adapter.write_text(source)
            subprocess.run(['git', 'apply', '-'], cwd=directory, input=patch, text=True, check=True)
            self.assertEqual(adapter.read_text(), 'first\nreplacement\nlast\n')

    def test_unscoped_file_and_overlapping_model_edits_are_rejected(self):
        for filename in ('../secrets.py', 'server/health/check_sources.py',
                         'provider-engine/tools/live-probe.mjs'):
            with self.subTest(filename=filename), self.assertRaises(ValueError):
                auto_fix.tracked_source(filename)
        with self.assertRaises(ValueError):
            auto_fix.make_patch('adapter.py', 'abcdef\n', {
                'edits': [{'old': 'abc', 'new': 'x'}, {'old': 'bc', 'new': 'y'}],
            })

    def test_daily_report_only_attempts_allowlisted_repeated_failures(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            config = root / 'repair.json'
            report = root / 'dashboard' / 'report.json'
            health.atomic_write(config, json.dumps({
                source: {'file': 'server/adapters/sample.py', 'evidence': 'documented schema change'}
                for source in ('vod:sample', 'vod:transient')
            }))
            health.atomic_write(report, json.dumps({'checkedAt': 'audit-1', 'sources': [
                {'id': 'vod:sample', 'status': 'Repeated probe failure'},
                {'id': 'vod:transient', 'status': 'Probe failed'},
                {'id': 'live:unconfigured', 'status': 'Repeated probe failure'},
            ]}))
            with mock.patch.dict(os.environ, {'REPAIR_CONFIG': str(config), 'OLLAMA_MODEL': 'fixture-repair'}), \
                    mock.patch.object(auto_fix, 'git', return_value=b'revision'), \
                    mock.patch.object(auto_fix, 'propose', return_value='candidate patch') as propose:
                auto_fix.run(report)
                auto_fix.run(report)
            propose.assert_called_once()
            patches = list((root / 'candidates').glob('*.patch'))
            self.assertEqual(len(patches), 1)
            self.assertEqual(patches[0].read_text(), 'candidate patch')
            entries = json.loads(report.with_name('repairs.json').read_text())['repairs']
            self.assertEqual(entries['live:unconfigured'], 'Manual triage')
            self.assertNotIn('vod:transient', entries)

    def test_unconfigured_model_leaves_repairs_pending(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            config = root / 'repair.json'
            report = root / 'report.json'
            health.atomic_write(config, '{"vod:sample": {}}')
            health.atomic_write(report, json.dumps({'checkedAt': 'audit-1', 'sources': [
                {'id': 'vod:sample', 'status': 'Repeated probe failure'},
            ]}))
            with mock.patch.dict(os.environ, {'REPAIR_CONFIG': str(config), 'OLLAMA_MODEL': ''}), \
                    mock.patch.object(auto_fix, 'git', return_value=b'revision'), \
                    mock.patch.object(auto_fix, 'propose') as propose:
                auto_fix.run(report)
            propose.assert_not_called()
            self.assertEqual(json.loads(report.with_name('repairs.json').read_text())['repairs']['vod:sample'],
                             'Repair model awaiting configuration')

    def test_repair_passes_long_timeout_and_configurable_context(self):
        with mock.patch.dict(os.environ, {'OLLAMA_REPAIR_TIMEOUT_SECONDS': '25200',
                                          'OLLAMA_REPAIR_CONTEXT': '16384'}), \
                mock.patch.object(auto_fix, 'tracked_source', return_value='source\n'), \
                mock.patch.object(auto_fix, 'chat', return_value={'edits': []}) as chat:
            auto_fix.propose('vod:sample', 'sample.py', 'Observed schema change', 'http://localhost', 'fixture')
        self.assertEqual(chat.call_args.kwargs['timeout'], 25200)
        self.assertEqual(chat.call_args.kwargs['context'], 16384)
        self.assertTrue(chat.call_args.kwargs['cpu_only'])

    def test_dashboard_does_not_attach_old_repairs_to_a_new_audit(self):
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory) / 'report.json'
            health.atomic_write(report, json.dumps({'checkedAt': 'new', 'sources': [
                {'id': 'vod:sample', 'status': 'Repeated probe failure'},
            ]}))
            health.atomic_write(report.with_name('repairs.json'), json.dumps({
                'audit': 'old', 'repairs': {'vod:sample': 'Old candidate'},
            }))
            dashboard.refresh(report)
            self.assertNotIn('Old candidate', report.with_name('index.html').read_text())

    def test_dashboard_distinguishes_server_results_and_escapes_output(self):
        html = dashboard.render({'checkedAt': 'now', 'sources': [
            {'id': '<script>example</script>', 'status': 'Catalogue reachable'},
        ]})
        self.assertNotIn('<script>', html)
        self.assertIn('Catalogue reachable', html)
        self.assertIn('No server playback result', html)

    def test_incomplete_live_retry_does_not_confirm_a_failure(self):
        results = health.live_with_retry(lambda ids=(): [] if ids else [
            {'id': 'sample', 'catalogue': 'failed'},
        ], 1, sleep=lambda _: None)
        self.assertEqual(results, {})


class LocalEmulatorTests(unittest.TestCase):
    def test_adb_target_is_local_and_fixed(self):
        with mock.patch.dict(os.environ, {
            'ANDROID_SERIAL': 'physical-box',
            'ADB_SERVER_SOCKET': 'tcp:192.0.2.10:5037',
            'ANDROID_ADB_SERVER_ADDRESS': '192.0.2.10',
        }):
            env = verify_vod.local_adb_env()
        self.assertEqual(env['ANDROID_SERIAL'], 'emulator-5560')
        self.assertEqual(env['ADB_SERVER_SOCKET'], 'tcp:127.0.0.1:5037')
        self.assertNotIn('ANDROID_ADB_SERVER_ADDRESS', env)

    def test_occupied_emulator_is_left_alone(self):
        with mock.patch.object(verify_vod.subprocess, 'run',
                               return_value=mock.Mock(stdout='emulator-5560\tdevice\n')), \
                mock.patch.object(verify_vod.subprocess, 'Popen') as launch:
            with self.assertRaisesRegex(RuntimeError, 'already in use'), verify_vod.local_emulator(None, {}):
                self.fail('Audit reached an existing emulator')
        launch.assert_not_called()

    def test_own_emulator_is_stopped_after_failed_playback(self):
        process = mock.Mock()
        process.poll.return_value = None
        with tempfile.TemporaryDirectory() as destination, \
                mock.patch.object(verify_vod.subprocess, 'run', return_value=mock.Mock(stdout='')), \
                mock.patch.object(verify_vod.subprocess, 'Popen', return_value=process) as launch, \
                mock.patch.object(verify_vod, 'wait_for_boot'):
            with self.assertRaisesRegex(RuntimeError, 'failed playback'):
                with verify_vod.local_emulator(Path(destination), {}):
                    raise RuntimeError('failed playback')
        self.assertIn('-no-window', launch.call_args.args[0])
        process.terminate.assert_called_once()
        process.wait.assert_called_once()


class PlaybackEvidenceTests(unittest.TestCase):
    def test_unverified_decoder_never_calls_vision(self):
        with mock.patch.object(verify_vod, 'chat') as chat:
            result = verify_vod.inspect({'title': 'Demo', 'status': 'no_decoded_video'}, None, {})
        chat.assert_not_called()
        self.assertEqual(result['result'], 'Playback not verified')

    def test_only_boolean_visual_verdict_passes_after_device_evidence(self):
        row = {'title': 'Demo', 'status': 'verified', 'screenProof': {
            'files': ['audit-12345678-1234-1234-1234-123456789abc-%d.jpg' % time for time in (10, 20, 30)],
            'continuous': True, 'captureComplete': True, 'advancedMs': 30_000,
        }}
        raw_jpeg = b'\xff\xd8example\xff\xd9'
        with tempfile.TemporaryDirectory() as directory, \
                mock.patch.object(verify_vod.subprocess, 'run', return_value=mock.Mock(stdout=raw_jpeg)):
            for value, expected in [(True, 'Verified playback'), (False, 'Screen evidence inconclusive'),
                                    (1, 'Screen evidence inconclusive')]:
                with self.subTest(value=value), mock.patch.object(verify_vod, 'chat',
                                                                  return_value={'visibleVideo': value}):
                    result = verify_vod.inspect(row, Path(directory), {})
                    self.assertEqual(result['result'], expected)
            with mock.patch.object(verify_vod, 'chat', side_effect=TimeoutError):
                result = verify_vod.inspect(row, Path(directory), {})
                self.assertEqual(result['result'], 'Vision check unavailable')


if __name__ == '__main__':
    unittest.main()
