import runpy
import threading
import unittest
from http.client import HTTPConnection
from pathlib import Path


class RestartTests(unittest.TestCase):
    def setUp(self):
        self.app = runpy.run_path(str(Path(__file__).with_name('servidor.py')))
        self.server = self.app['LocalServer'](('127.0.0.1', 0), self.app['Handler'])
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)

    def restart(self, token):
        conn = HTTPConnection(*self.server.server_address, timeout=5)
        self.addCleanup(conn.close)
        conn.request('POST', '/api/server/restart', b'{"uid":"test"}', {
            'Content-Type': 'application/json', 'Host': 'localhost:8000',
            'Origin': 'http://localhost:8000', 'X-Clusiv-Space-Token': token})
        return conn.getresponse().status

    def test_requires_session(self):
        self.assertEqual(self.restart(''), 403)
        self.assertFalse(self.server.restarting)

    def test_busy_server_stays_up(self):
        self.server.active_posts = 1
        self.assertEqual(self.restart(self.app['TOKEN']), 409)
        self.assertFalse(self.server.restarting)

    def test_idle_server_accepts_restart(self):
        self.assertEqual(self.restart(self.app['TOKEN']), 202)
        self.assertTrue(self.server.restarting)
