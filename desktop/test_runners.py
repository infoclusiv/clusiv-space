import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import Mock, patch
import runners


class GravityTests(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.g = runners.Gravity(Path(folder.name), lambda p, data: p.write_bytes(data))
        self.g.registration = Mock(return_value='gravity-pc')
        self.g.processes = Mock(return_value=([], [], []))

    @patch('runners.subprocess.Popen')
    def test_auto_start_once(self, launch):
        launch.return_value.poll.return_value = None
        self.g.boot()
        launch.assert_not_called()
        self.g.request('automatic', True)
        self.g.boot()
        self.g.request('start')
        launch.assert_called_once()
        self.assertEqual(launch.call_args.args[0][-1], str(self.g.root / 'run.cmd'))
        self.assertEqual(launch.call_args.kwargs['cwd'], self.g.root)
        self.g.request('automatic', False)
        self.assertFalse(self.g.automatic())

    @patch('runners.subprocess.Popen')
    def test_existing_and_busy(self, launch):
        listener = Mock()
        self.g.processes.return_value = ([listener], [Mock()], [])
        self.assertEqual(self.g.request('start')['active'], 1)
        launch.assert_not_called()
        with self.assertRaises(ValueError):
            self.g.request('stop')
        listener.terminate.assert_not_called()

    def test_stop_idle(self):
        listener = Mock()
        listener.children.return_value = []
        self.g.processes.side_effect = [([listener], [], []), ([listener], [], []), ([], [], [])]
        self.assertEqual(self.g.request('stop')['status'], 'Stopped')
        listener.terminate.assert_called_once()

    def test_rejects_invalid_input(self):
        with self.assertRaises(ValueError):
            self.g.request('automatic', 'false')
        with self.assertRaises(ValueError):
            self.g.request('custom')
        self.g.registration.return_value = None
        with self.assertRaises(ValueError):
            self.g.request('start')
