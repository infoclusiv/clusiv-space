"""Windows launcher tests. No browser or personal Chrome profile is opened."""
import sys
import unittest
from contextlib import nullcontext
from unittest.mock import Mock, patch

if sys.platform == 'win32':
    import browser_tabs as tabs


@unittest.skipUnless(sys.platform == 'win32', 'Windows taskbar launcher')
class RestoreTests(unittest.TestCase):
    def setUp(self):
        self.now = 0
        self.opened = False
        self.chrome = Mock(return_value='chrome.exe')
        self.start = Mock()
        self.select = Mock()
        self.layout = lambda: {}
        self.target = None

        def wait(seconds):
            self.now += seconds

        def windows(chrome_only=False):
            if self.opened:
                return [(1, True)]
            return [(hwnd, False) for hwnd in self.layout()]

        def find(hwnd, activate, counts):
            count = self.layout()[hwnd]
            if count and counts is not None:
                counts[hwnd] = count
            return self.target == hwnd

        for name, value in {
            'time': Mock(monotonic=lambda: self.now, sleep=wait),
            'subprocess': Mock(Popen=self.start),
            'default_chrome': self.chrome,
            'windows': windows,
            'find_tab': find,
            'restore': self.select,
            'launch_lock': lambda: nullcontext(True),
        }.items():
            change = patch.object(tabs, name, value)
            change.start()
            self.addCleanup(change.stop)
        self.new_tab = Mock(side_effect=lambda: setattr(self, 'opened', True))

    def test_late_second_window(self):
        def session():
            if not self.start.called or self.now < .5:
                return {}
            if self.now < 3:
                return {1: 0}  # window exists, tab list not available yet
            if self.now < 4.5:
                return {1: 1}
            if self.now < 6:
                return {1: 8}
            return {1: 8, 2: 3}
        self.layout = session
        self.target = 2
        tabs.open_once(self.new_tab)
        self.start.assert_called_once_with(['chrome.exe'])
        self.new_tab.assert_not_called()
        self.assertGreaterEqual(self.now, 6)

    def test_restored_session_without_app(self):
        self.layout = lambda: {1: 4} if self.start.called else {}
        tabs.open_once(self.new_tab)
        tabs.open_once(self.new_tab)
        self.start.assert_called_once_with(['chrome.exe'])
        self.new_tab.assert_called_once_with()
        self.assertGreaterEqual(self.now, 2)

    def test_already_open_browser(self):
        self.layout = lambda: {1: 3}
        self.target = 1
        tabs.open_once(self.new_tab)
        self.start.assert_not_called()
        self.new_tab.assert_not_called()
        self.assertEqual(self.now, 0)

    def test_different_default_browser(self):
        self.chrome.return_value = None
        tabs.open_once(self.new_tab)
        self.start.assert_not_called()
        self.new_tab.assert_called_once_with()

    def test_start_failed(self):
        self.start.side_effect = OSError
        tabs.open_once(self.new_tab)
        self.new_tab.assert_called_once_with()


if __name__ == '__main__':
    unittest.main()
