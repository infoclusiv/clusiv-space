import io
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import transcription as tool


class TranscriptionTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        exe = self.root / 'python.exe'
        exe.touch()
        self.options = dict(action='start', exe=str(exe), language='es', ext='wav')

    def test_invalid_links(self):
        for url in ('http://x.com/a/status/1234567890', 'https://x.com.evil/a/status/1234567890',
                    'https://x.com/a/status/123', 'https://twitter.com/a/other/1234567890'):
            with self.assertRaises(ValueError):
                tool.post_url(url)

    def fake_run(self, args, folder, name, env):
        if name == 'yt-dlp':
            self.assertEqual(args[-1], 'https://x.com/user/status/1234567890')
            self.assertIn('250M', args)
            (folder / 'audio.mp3').write_bytes(b'media')
        else:
            self.assertEqual(args[1:3], ['-m', 'whisperx'])
            self.assertEqual(args[-2:], ['--language', 'es'])
            self.assertEqual(Path(args[3]).read_bytes(), b'media')
            for ext in tool.FORMATS:
                (folder / ('audio.' + ext)).write_text('transcripción', encoding='utf8')

    def test_x(self):
        self.options['url'] = 'https://twitter.com/user/status/1234567890?s=20'
        with patch.object(tool, 'downloader', return_value=['yt-dlp']), patch.object(tool, 'run', self.fake_run):
            stage, output = tool.process(self.root, self.options)
        self.assertEqual(stage['id'], output['id'])
        self.assertIn('mp3', output['files'])
        audio = tool.request(self.root, dict(action='download', id=output['id'], ext='mp3'))
        self.assertEqual(audio.read_bytes(), b'media')

    def test_repeat_preserves_previous_files(self):
        with patch.object(tool, 'run', self.fake_run):
            first = tool.request(self.root, self.options, io.BytesIO(b'media'), 5)
            previous = self.root / first['id'] / 'audio.txt'
            previous.write_text('previous')
            second = tool.request(self.root, self.options, io.BytesIO(b'media'), 5)
        self.assertNotEqual(first['id'], second['id'])
        self.assertEqual(previous.read_text(), 'previous')
        self.assertEqual(second['text'], 'transcripción')
        self.assertEqual(second['files'], list(tool.FORMATS))

    def test_reject_invalid_input(self):
        for fields in (dict(language='bad'), dict(ext='../bad'), dict(exe=__file__)):
            with self.assertRaises(ValueError):
                tool.request(self.root, {**self.options, **fields}, io.BytesIO(b'media'), 5)
        with self.assertRaises(ValueError):
            tool.request(self.root, dict(action='download', id='../', ext='txt'))
        with self.assertRaises(ValueError):
            tool.request(self.root, dict(action='download', id='a'*32, ext='log'))
