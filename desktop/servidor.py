"""Clusiv Space local server and independent, read-only snapshot storage (stdlib only)."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.request import urlopen
from datetime import datetime, timedelta
import ctypes, hashlib, json, os, re, secrets, sys, threading, time, uuid, webbrowser

ROOT = Path(__file__).resolve().parent
HOST, PORT = '127.0.0.1', 8000
URL = f'http://localhost:{PORT}/'
MARKER = b'ClusivSpace-local-v3-config'
ORIGINS = {f'http://localhost:{PORT}', f'http://127.0.0.1:{PORT}'}
TOKEN = secrets.token_urlsafe(32)
DATA_ROOT = Path(os.environ.get('LOCALAPPDATA', str(Path.home() / '.local' / 'share')))
LEGACY_DATA = DATA_ROOT / 'FlowSpace'
DATA = DATA_ROOT / 'Clusiv Space'
BACKUPS = DATA / 'Backups'
CONFIG = DATA / 'backup-settings.json'
FIREBASE_CONFIG = ROOT / 'firebase-config.local.json'
LOCK = threading.RLock()
HEARTBEATS = {}
LAUNCHED = {}
PROJECT = 'gen-lang-client-0253551104'
DATABASE = 'ai-studio-android-recordat-9d43f46d-bae2-4de2-9618-2f092f409bf0'
MAX_BYTES = 64 * 1024 * 1024


def canonical(obj):
    return json.dumps(obj, ensure_ascii=False, sort_keys=True, separators=(',', ':'), allow_nan=False).encode('utf-8')


def atomic_write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.with_name('.' + path.name + '.' + uuid.uuid4().hex + '.tmp')
    try:
        with open(temp, 'xb') as f:
            f.write(data); f.flush(); os.fsync(f.fileno())
        os.replace(temp, path)
    finally:
        if temp.exists(): temp.unlink()


def config():
    if not CONFIG.exists(): return {'accounts': {}, 'active': None}
    return json.loads(CONFIG.read_text(encoding='utf-8'))


def save_config(c):
    atomic_write(CONFIG, canonical(c))


def uid_key(uid):
    if not isinstance(uid, str) or not uid or len(uid) > 128 or '/' in uid:
        raise ValueError('Invalid account.')
    return hashlib.sha256(uid.encode()).hexdigest()


def account_folder(uid): return BACKUPS / uid_key(uid)


def preferences(c, uid):
    key = uid_key(uid)
    if key not in c['accounts']:
        c['accounts'][key] = {'enabled': True, 'time': '20:00'}
        c['active'] = key
        save_config(c)
    return c['accounts'][key]


def backup_files(folder):
    # Historic names remain readable; order by the timestamp, not the brand prefix.
    return sorted([*folder.glob('FlowSpace_*.json'), *folder.glob('ClusivSpace_*.json')],
                  key=lambda path: path.name.split('_', 1)[1], reverse=True)


def latest(folder):
    # Names are unique, UTC sortable. Ignore temporary and unrelated files.
    for path in backup_files(folder):
        try:
            envelope = json.loads(path.read_text(encoding='utf-8'))
            payload = envelope['payload']
            if envelope['sha256'] != hashlib.sha256(canonical(payload)).hexdigest(): continue
            if uid_key(payload['uid']) != folder.name: continue
            return {'file': path.name, 'savedAt': payload['savedAt'], 'reminders': len(payload['reminders']), 'notes': len(payload['notes'])}
        except (OSError, ValueError, KeyError, TypeError): continue
    return None


def slot(pref, now=None):
    now = now or datetime.now().astimezone()
    h, m = map(int, pref['time'].split(':'))
    target = now.replace(hour=h, minute=m, second=0, microsecond=0)
    if now < target: target -= timedelta(days=1)
    return target


def due(pref, last, now=None):
    if not pref['enabled']: return False
    if not last: return True
    return datetime.fromisoformat(last['savedAt']) < slot(pref, now)


def startup_state():
    if sys.platform != 'win32': return False
    import winreg
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r'Software\Microsoft\Windows\CurrentVersion\Run') as k:
            return winreg.QueryValueEx(k, 'Clusiv Space')[0] == startup_command()
    except FileNotFoundError: return False


def startup_command():
    return '"' + str(Path(os.environ.get('WINDIR', r'C:\Windows')) / 'System32' / 'wscript.exe') + '" "' + str(ROOT / 'Abrir_Clusiv_Space.vbs') + '"'


def set_startup(enabled):
    if sys.platform != 'win32': raise ValueError('Startup is available on Windows only.')
    import winreg
    with winreg.CreateKey(winreg.HKEY_CURRENT_USER, r'Software\Microsoft\Windows\CurrentVersion\Run') as k:
        # CreateKey defaults to write access.
        if enabled: winreg.SetValueEx(k, 'Clusiv Space', 0, winreg.REG_SZ, startup_command())
        else:
            try: winreg.DeleteValue(k, 'Clusiv Space')
            except FileNotFoundError: pass
    return startup_state()


def status(uid):
    c = config(); p = preferences(c, uid); key = uid_key(uid)
    # The most recently authenticated account is the only account we can reopen.
    if c['active'] != key:
        c['active'] = key; save_config(c)
    HEARTBEATS[key] = time.monotonic()
    folder = account_folder(uid); last = latest(folder)
    return {'enabled': p['enabled'], 'time': p['time'], 'due': due(p, last), 'last': last,
            'count': len(backup_files(folder)), 'folder': str(folder),
            'startup': startup_state(), 'windows': sys.platform == 'win32'}


def validate_payload(payload, uid):
    if not isinstance(payload, dict) or payload.get('uid') != uid or payload.get('project') != PROJECT or payload.get('database') != DATABASE or payload.get('schema') != 1:
        raise ValueError('Backup does not match this account or database.')
    for group in ('reminders', 'notes'):
        records = payload.get(group)
        if not isinstance(records, list): raise ValueError('Invalid backup collection.')
        seen = set()
        for item in records:
            if not isinstance(item, dict): raise ValueError('Invalid document.')
            id_, data = item.get('id'), item.get('data')
            if not isinstance(id_, str) or not id_ or '/' in id_ or id_ in ('.','..') or id_ in seen or not isinstance(data, dict): raise ValueError('Invalid or duplicate document ID.')
            if data.get('userId', uid) != uid: raise ValueError('Document belongs to another account.')
            seen.add(id_)
    canonical(payload)


def write_backup(uid, payload, automatic=False):
    validate_payload(payload, uid)
    c = config(); p = preferences(c, uid); folder = account_folder(uid)
    if automatic and not due(p, latest(folder)): return {'skipped': True}
    # Server time is authoritative for schedule bookkeeping; source read times are preserved.
    payload = dict(payload, savedAt=datetime.now().astimezone().isoformat())
    envelope = {'format': 'Clusiv Space backup', 'payload': payload, 'sha256': hashlib.sha256(canonical(payload)).hexdigest()}
    name = 'ClusivSpace_' + datetime.utcnow().strftime('%Y%m%dT%H%M%S_%fZ') + '_' + uuid.uuid4().hex[:8] + '.json'
    path = folder / name
    raw = json.dumps(envelope, ensure_ascii=False, indent=2, allow_nan=False).encode('utf-8')
    atomic_write(path, raw)
    # Confirm bytes really reached disk before reporting success.
    if path.read_bytes() != raw: raise OSError('Backup read-back verification failed.')
    return {'file': name}


def verify_backup(uid, envelope):
    if not isinstance(envelope, dict) or envelope.get('format') not in ('FlowSpace backup', 'Clusiv Space backup'): raise ValueError('Not a Clusiv Space or legacy FlowSpace backup file.')
    p = envelope.get('payload'); validate_payload(p, uid)
    if envelope.get('sha256') != hashlib.sha256(canonical(p)).hexdigest(): raise ValueError('Backup checksum mismatch.')
    return {'valid': True}


class Handler(BaseHTTPRequestHandler):
    def local_host(self): return self.headers.get('Host') in {f'localhost:{PORT}', f'127.0.0.1:{PORT}'}
    def reply(self, code, data, kind='application/json; charset=utf-8'):
        if not isinstance(data, bytes): data = canonical(data)
        self.send_response(code); self.send_header('Content-Type', kind)
        self.send_header('Content-Length', str(len(data))); self.send_header('Cache-Control','no-store')
        self.send_header('X-Content-Type-Options','nosniff'); self.send_header('Cross-Origin-Resource-Policy','same-origin')
        self.send_header('X-Frame-Options','DENY'); self.end_headers(); self.wfile.write(data)
    def do_GET(self):
        if not self.local_host(): return self.reply(403, {'error':'Local host required.'})
        path = self.path.split('?',1)[0]
        if path == '/__clusiv_space_health': return self.reply(200, MARKER, 'text/plain; charset=utf-8')
        if path == '/api/session': return self.reply(200, {'token':TOKEN})
        if path == '/api/firebase-config':
            try:
                cfg = json.loads(FIREBASE_CONFIG.read_text(encoding='utf-8'))
                required = ('apiKey', 'authDomain', 'projectId', 'storageBucket', 'messagingSenderId', 'appId')
                if set(cfg) != set(required) or not all(isinstance(cfg[k], str) and cfg[k] for k in required) or cfg['projectId'] != PROJECT:
                    raise ValueError('Invalid Firebase client configuration.')
                return self.reply(200, cfg)
            except (OSError, ValueError, TypeError, KeyError):
                return self.reply(503, {'error':'Missing or invalid local Firebase configuration.'})
        if path in ('/', '/index.html', '/ai_studio_code.html'): return self.reply(200, (ROOT/'index.html').read_bytes(), 'text/html; charset=utf-8')
        self.reply(404, {'error':'Not found.'})
    def do_POST(self):
        if not self.local_host() or self.headers.get('Origin') not in ORIGINS or not secrets.compare_digest(self.headers.get('X-Clusiv-Space-Token',''), TOKEN) or self.headers.get('Content-Type','').split(';')[0] != 'application/json':
            return self.reply(403, {'error':'Local same-origin request required.'})
        try:
            size = int(self.headers.get('Content-Length','0'))
            if not 0 < size <= MAX_BYTES: return self.reply(413, {'error':'Invalid backup size.'})
            data = json.loads(self.rfile.read(size)); uid = data['uid']; uid_key(uid)
            with LOCK:
                if self.path == '/api/backup/status': result = status(uid)
                elif self.path == '/api/backup/settings':
                    t = data['time']; enabled = data['enabled']
                    if not isinstance(enabled,bool) or not isinstance(t,str) or not re.fullmatch(r'(?:[01]\d|2[0-3]):[0-5]\d', t): raise ValueError('Invalid daily schedule.')
                    c = config(); p = preferences(c,uid); p.update(enabled=enabled,time=t); save_config(c); result = status(uid)
                elif self.path == '/api/backup/save':
                    result = write_backup(uid,data['payload'],data.get('automatic') is True); result.update(status(uid))
                elif self.path == '/api/backup/verify': result = verify_backup(uid,data['envelope'])
                elif self.path == '/api/backup/open':
                    folder = account_folder(uid); folder.mkdir(parents=True, exist_ok=True)
                    if sys.platform != 'win32': raise ValueError('Open the folder manually on this system.')
                    os.startfile(str(folder)); result = {'ok': True}
                elif self.path == '/api/startup':
                    if not isinstance(data['enabled'],bool): raise ValueError('Invalid startup preference.')
                    result = {'startup':set_startup(data['enabled'])}
                else: return self.reply(404,{'error':'Not found.'})
            self.reply(200,result)
        except (ValueError, KeyError, TypeError) as e: self.reply(400,{'error':str(e)})
        except Exception as e: self.reply(500,{'error':str(e)})
    def log_message(self,*args): pass


def scheduler():
    # Reopen the default browser once per due slot if no active authenticated tab.
    # No Firebase credentials are ever copied out of the browser.
    while True:
        time.sleep(30)
        try:
            with LOCK:
                c = config(); key = c.get('active'); p = c['accounts'].get(key)
                if not p or not p['enabled']: continue
                if not re.fullmatch(r'[a-f0-9]{64}',key): continue
                now = datetime.now().astimezone(); last = latest(BACKUPS/key)
                # Only reopen after the scheduled time today, not for yesterday's catch-up.
                target = slot(p,now)
                if target.date() != now.date() or not due(p,last,now): continue
                if time.monotonic()-HEARTBEATS.get(key,-1e12) < 120: continue
                marker = target.date().isoformat()
                if LAUNCHED.get(key) == marker: continue
                LAUNCHED[key] = marker
            webbrowser.open(URL)
        except Exception as e: print('Backup scheduler:',e,file=sys.stderr)


def show_error(message):
    if sys.platform == 'win32': ctypes.windll.user32.MessageBoxW(None,str(message),'Clusiv Space',0x10)
    else: print(message,file=sys.stderr)


def open_browser():
    if not webbrowser.open(URL): raise RuntimeError(f'Could not open browser. Open {URL} manually.')


def main():
    if LEGACY_DATA.exists() and not DATA.exists():
        raise RuntimeError('Legacy data found. Run scripts/migrate-clusiv-space-data.py before starting Clusiv Space.')
    if not (ROOT/'index.html').is_file(): raise RuntimeError('Extract all files together.')
    try: server = ThreadingHTTPServer((HOST,PORT),Handler)
    except OSError:
        try:
            with urlopen(URL+'__clusiv_space_health',timeout=2) as r: marker=r.read()
            if marker != MARKER: raise RuntimeError('An older server or another program is using port 8000. Stop it first (see LEEME).')
        except Exception as exc: raise RuntimeError('Port 8000 is occupied. Stop the old server before upgrading.') from exc
        open_browser(); return
    with server:
        threading.Thread(target=scheduler,daemon=True).start()
        open_browser(); server.serve_forever()

if __name__ == '__main__':
    try: main()
    except Exception as exc: show_error(exc); sys.exit(1)
