"""Local GitHub Actions controls. Only the fixed Gravity installation is managed."""
import json
import os
from pathlib import Path
import subprocess
import threading

try:
    import psutil
except ImportError:
    psutil = None


class Gravity:
    def __init__(self, data, atomic_write):
        self.root = Path.home() / 'actions-runner-gravity'
        self.settings = data / 'runners.json'
        self.write = atomic_write
        self.lock = threading.Lock()
        self.launcher = None
        self.error = ''

    def automatic(self):
        if not self.settings.exists():
            return False
        return json.loads(self.settings.read_text(encoding='utf-8')).get('gravity') is True

    def registration(self):
        try:
            cfg = json.loads((self.root / '.runner').read_text(encoding='utf-8-sig'))
            if cfg['gitHubUrl'].rstrip('/').lower() != 'https://github.com/infoclusiv/gravity':
                return None
            if not all((self.root / f).is_file() for f in ('run.cmd', 'bin/Runner.Listener.exe')):
                return None
            return cfg['agentName']
        except (OSError, ValueError, KeyError, TypeError, AttributeError):
            return None

    def processes(self):
        if not psutil:
            raise ValueError('Install psutil in the local server Python environment.')
        listeners, workers, launchers = [], [], []
        for proc in psutil.process_iter(['name']):
            try:
                name = (proc.info['name'] or '').lower()
                if name == 'cmd.exe':
                    args = proc.cmdline()
                    if args and Path(args[-1].strip('"')) == self.root / 'run.cmd':
                        launchers.append(proc)
                elif name in ('runner.listener.exe', 'runner.worker.exe'):
                    if Path(proc.exe()) != self.root / 'bin' / name:
                        continue
                    if name == 'runner.worker.exe':
                        workers.append(proc)
                    elif 'run' in proc.cmdline()[1:]:
                        listeners.append(proc)
            except (psutil.NoSuchProcess, psutil.AccessDenied):
                continue
        return listeners, workers, launchers

    def start(self):
        if not self.registration():
            raise ValueError('Check the Gravity runner installation and repository.')
        if self.launcher and self.launcher.poll() is None:
            return
        if any(self.processes()):
            return
        cmd = Path(os.environ['SystemRoot']) / 'System32' / 'cmd.exe'
        self.launcher = subprocess.Popen(
            [str(cmd), '/d', '/c', str(self.root / 'run.cmd')], cwd=self.root,
            creationflags=subprocess.CREATE_NO_WINDOW, stdin=subprocess.DEVNULL,
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.error = ''

    def stop(self):
        listeners, workers, wrappers = self.processes()
        if workers:
            raise ValueError('Gravity is running a job. Wait for it to finish.')
        if len(listeners) != 1 or len(wrappers) > 1 or not self.registration():
            raise ValueError('Wait for one Gravity listener to be running.')
        listener = listeners[0]
        if listener.children() or self.processes()[1]:
            raise ValueError('Gravity is busy. Try again after the job finishes.')
        # Stop only this installation's idle listener, never the parent terminal.
        listener.terminate()
        listener.wait(timeout=5)
        self.launcher = None
        self.error = ''

    def request(self, action, enabled=None):
        with self.lock:
            if action == 'automatic':
                if not isinstance(enabled, bool):
                    raise ValueError('Invalid startup setting.')
                self.write(self.settings, json.dumps({'gravity': enabled}).encode())
            elif action == 'start':
                self.start()
            elif action == 'stop':
                self.stop()
            elif action != 'status':
                raise ValueError('Unknown runner action.')
            listeners, workers, wrappers = self.processes()
            if self.launcher and self.launcher.poll() is not None:
                if not listeners:
                    self.error = 'Gravity exited. Check the runner diagnostics in _diag.'
                self.launcher = None
            agent = self.registration()
            status = ('Busy' if workers else 'Running' if listeners else
                      'Starting' if wrappers or self.launcher else 'Stopped' if agent else 'Unavailable')
            return dict(project='Gravity', repository='infoclusiv/gravity', agent=agent,
                        status=status, active=int(bool(listeners)), automatic=self.automatic(),
                        error=self.error if not listeners else '')

    def boot(self):
        try:
            if self.automatic():
                self.request('start')
        except Exception as exc:
            self.error = str(exc)
