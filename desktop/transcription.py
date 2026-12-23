"""Local transcription. Each run owns a new output directory."""
import os
import re
import shutil
import subprocess
import tempfile
import uuid
from pathlib import Path

FORMATS = ('txt', 'srt', 'vtt', 'tsv', 'json')
MEDIA = ('mp3', 'wav', 'm4a', 'mp4', 'flac', 'ogg')


def detect():
    cli = shutil.which('whisperx.exe')
    if cli:
        return cli
    roots = [Path(os.environ[k]) for k in ('CONDA_PREFIX', 'VIRTUAL_ENV') if os.getenv(k)]
    for home in (Path.home(), Path(os.getenv('ProgramData', 'C:/ProgramData'))):
        for name in ('miniconda3', 'anaconda3', 'miniforge3', 'mambaforge', '.conda'):
            base = home / name
            roots.append(base)
            roots.extend(sorted((base / 'envs').glob('*'), key=lambda p: 'whisper' not in p.name.lower()))
    for root in roots:
        cli = root / 'Scripts/whisperx.exe'
        if cli.is_file():
            return str(cli)
        if (root / 'python.exe').is_file() and (root / 'Lib/site-packages/whisperx/__main__.py').is_file():
            return str(root / 'python.exe')
    return ''


def executable(value):
    path = Path(value or detect())
    if path.drive.startswith(chr(92) * 2) or not path.is_absolute() or path.name.lower() not in ('python.exe', 'whisperx.exe') or not path.is_file():
        raise ValueError('Selecciona whisperx.exe o python.exe en Configuración.')
    return path


def post_url(value):
    url = re.split(r'[?#]', value.strip())[0].rstrip('/')
    match = re.fullmatch(r'https://(?:(?:www|mobile)\.)?(?:twitter|x)\.com/([a-zA-Z0-9_]{1,15}/status/[0-9]{10,22})', url)
    if not match:
        raise ValueError('Usa el enlace HTTPS de una publicación de X o Twitter.')
    return 'https://x.com/' + match[1]


def run(args, folder, name, env):
    log = folder / (name + '.log')
    with log.open('wb') as output:
        result = subprocess.run(args, env=env, stdout=output, stderr=subprocess.STDOUT,
                                creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
    if result.returncode:
        with log.open('rb') as source:
            source.seek(max(0, log.stat().st_size - 1000))
            raise ValueError(f'{name} falló. Registro: {log}\n' + source.read().decode('utf8', 'replace'))


def downloader():
    for name in ('py', 'python'):
        exe = shutil.which(name + '.exe')
        if exe and subprocess.run([exe, '-m', 'yt_dlp', '--version'], capture_output=True,
                                  creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0)).returncode == 0:
            return [exe, '-m', 'yt_dlp']
    cli = shutil.which('yt-dlp.exe')
    if not cli:
        raise ValueError('Instala yt-dlp para descargar desde X.')
    return [cli]


def process(root, options, stream=None, size=0):
    exe = executable(options.get('exe'))
    language = options['language']
    if language not in ('auto', 'es', 'en'):
        raise ValueError('Idioma no válido.')
    base = exe.parent.parent if exe.parent.name.lower() == 'scripts' else exe.parent
    env = os.environ.copy()
    libs = base / 'Library/bin'
    env['PATH'] = os.pathsep.join(map(str, [base / 'Scripts', base, libs, env.get('PATH', '')]))
    env['PYTHONIOENCODING'] = 'utf-8'
    if libs.is_dir():
        env['CONDA_PREFIX'] = str(base)
    if stream is None:
        url = post_url(options['url'])
    elif options['ext'] not in MEDIA or size <= 0:
        raise ValueError('Archivo de audio no válido.')
    folder = root / uuid.uuid4().hex
    folder.mkdir(parents=True)
    with tempfile.TemporaryDirectory() as temp:
        if stream is None:
            audio = folder / 'audio.mp3'
            run(downloader() + ['--ignore-config', '--no-playlist', '--max-filesize', '250M',
                '-f', 'bestaudio/best', '-x', '--audio-format', 'mp3', '-o', str(folder / 'audio.%(ext)s'), url],
                folder, 'yt-dlp', {**os.environ, 'PATH': os.environ['PATH'] + os.pathsep + env['PATH']})
            if not audio.is_file():
                raise ValueError('No se obtuvo audio de X. Comprueba el vídeo y el límite de 250 MB.')
            yield {'id': folder.name}
        else:
            audio = Path(temp) / ('audio.' + options['ext'])
            with audio.open('xb') as target:
                while size:
                    chunk = stream.read(min(size, 1024 * 1024))
                    if not chunk:
                        raise ValueError('Transferencia incompleta.')
                    target.write(chunk)
                    size -= len(chunk)
        args = [str(exe)]
        if exe.name.lower() == 'python.exe':
            args.extend(['-m', 'whisperx'])
        args.extend([str(audio), '--output_dir', str(folder), '--output_format', 'all'])
        if language != 'auto':
            args.extend(['--language', language])
        run(args, folder, 'WhisperX', env)
    files = [ext for ext in (*FORMATS, 'mp3') if (folder / ('audio.' + ext)).is_file()]
    if 'txt' not in files:
        raise ValueError(f'WhisperX no produjo texto. Revisa {folder}')
    yield dict(id=folder.name, files=files, text=(folder / 'audio.txt').read_text(encoding='utf-8-sig'))


def request(root, data, stream=None, size=0):
    action = data['action']
    if action == 'detect':
        return {'exe': detect()}
    if action == 'browse':
        from tkinter import Tk, filedialog
        window = Tk()
        try:
            window.withdraw()
            window.attributes('-topmost', True)
            path = filedialog.askopenfilename(parent=window, filetypes=[('WhisperX', 'whisperx.exe python.exe')])
            return {'exe': str(executable(path)) if path else ''}
        finally:
            window.destroy()
    if action == 'start':
        if stream is None:
            raise ValueError('Falta el archivo local.')
        return next(process(root, data, stream, size))
    if not re.fullmatch('[a-f0-9]{32}', data['id']):
        raise ValueError('Sesión no válida.')
    folder = root / data['id']
    if action == 'open':
        os.startfile(str(folder))
        return {}
    if action == 'download' and data['ext'] in (*FORMATS, 'mp3'):
        return folder / ('audio.' + data['ext'])
    raise ValueError('Acción no válida.')
