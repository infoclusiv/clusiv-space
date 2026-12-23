"""Find the local app in Chromium's tab strip using Windows UI Automation."""
import ctypes as c
from ctypes import wintypes as w
from contextlib import contextmanager
from pathlib import Path
import subprocess
import time
import uuid
import winreg

user = c.WinDLL("user32", use_last_error=True)
kernel = c.WinDLL("kernel32", use_last_error=True)
ole = c.OleDLL("ole32")
ptr = c.c_void_p
kernel.CreateMutexW.restype = w.HANDLE
user.SetForegroundWindow.argtypes = [w.HWND]
user.IsIconic.argtypes = [w.HWND]
user.ShowWindowAsync.argtypes = [w.HWND, c.c_int]
enum_callback = c.WINFUNCTYPE(w.BOOL, w.HWND, w.LPARAM)
TITLE = "Clusiv Space 3.0 RC1 — Tasks, Reminders and Notes"


@contextmanager
def launch_lock():
    # Separate shortcut invocations run in separate Python processes.
    handle = kernel.CreateMutexW(None, False, r"Local\ClusivSpace.Browser.8000")
    if not handle:
        raise c.WinError(c.get_last_error())
    handle = w.HANDLE(handle)
    try:
        acquired = kernel.WaitForSingleObject(handle, 8000) in (0, 0x80)
        try:
            yield acquired
        finally:
            if acquired:
                kernel.ReleaseMutex(handle)
    finally:
        kernel.CloseHandle(handle)


def default_chrome():
    """Use Chrome's normal profile and startup preferences only if it handles HTTP."""
    choice = r"Software\Microsoft\Windows\Shell\Associations\UrlAssociations\http\UserChoice"
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, choice) as key:
            prog_id = winreg.QueryValueEx(key, "ProgId")[0]
        if not prog_id.lower().startswith("chromehtml"):
            return None
    except OSError:
        return None
    app_path = r"Software\Microsoft\Windows\CurrentVersion\App Paths\chrome.exe"
    for hive in (winreg.HKEY_CURRENT_USER, winreg.HKEY_LOCAL_MACHINE):
        try:
            exe = Path(winreg.QueryValue(hive, app_path).strip('"'))
            if exe.is_absolute() and exe.name.lower() == 'chrome.exe' and exe.is_file():
                return exe
        except OSError:
            continue
    return None


def windows(chrome_only=False):
    result = []
    suffix = "Google Chrome" if chrome_only else ("Google Chrome", "Microsoft Edge", "Brave", "Chromium")
    @enum_callback
    def collect(hwnd, _):
        name = c.create_unicode_buffer(128)
        if user.IsWindowVisible(w.HWND(hwnd)):
            user.GetClassNameW(w.HWND(hwnd), name, len(name))
            if name.value == "Chrome_WidgetWin_1":
                title = c.create_unicode_buffer(512)
                user.GetWindowTextW(w.HWND(hwnd), title, len(title))
                if title.value.endswith(suffix):
                    result.append((hwnd, title.value.startswith(TITLE)))
        return True
    user.EnumWindows(collect, 0)
    return result


# Minimal bindings to UIAutomationClient.h. Use system COM interfaces so the
# isolated pythonw launcher doesn't require extra packages.
class Variant(c.Structure):
    _fields_ = [('vt', c.c_ushort), ('reserved', c.c_ushort * 3),
                ('value', c.c_long), ('padding', c.c_byte * (2*c.sizeof(ptr)-4))]


def call(obj, slot, *args):
    vtable = c.cast(obj, c.POINTER(c.POINTER(ptr))).contents
    method = c.WINFUNCTYPE(c.HRESULT, ptr, *(type(arg) for arg in args))(vtable[slot])
    return method(obj, *args)


@contextmanager
def automation():
    ole.CoInitializeEx(None, 0)
    refs = []
    def query(obj, slot, *args):
        out = ptr()
        call(obj, slot, *args, c.pointer(out))
        if out.value:
            refs.append(out)
        return out
    try:
        api = ptr()
        clsid = uuid.UUID("ff48dba4-60ef-4201-aa87-54103eef594e").bytes_le
        iid = uuid.UUID("30cbe57d-d9d0-452a-ab13-7ac5ac4825ee").bytes_le
        ole.CoCreateInstance(clsid, None, 1, iid, c.byref(api))
        refs.append(api)
        yield api, query
    finally:
        for ref in reversed(refs):
            call(ref, 2)  # IUnknown::Release
        ole.CoUninitialize()


def find_tab(hwnd, activate, counts=None):
    with automation() as (api, query):
        window = query(api, 6, w.HWND(hwnd))  # ElementFromHandle
        if not window:
            return False
        # A site may have its own tab list before Chrome's in the UI tree.
        # Search all TabItems instead of assuming the first list is Chrome's.
        condition = query(api, 23, c.c_int(30003), Variant(vt=3, value=50019))
        tabs = query(window, 6, c.c_int(4), condition)  # FindAll(Descendants)
        if not tabs:
            return False
        count = c.c_int()
        call(tabs, 3, c.pointer(count))
        if counts is not None and count.value:
            counts[hwnd] = count.value
        for i in range(count.value):
            tab = query(tabs, 4, c.c_int(i))
            if not tab:
                continue
            name = ptr()
            call(tab, 23, c.pointer(name))  # CurrentName (BSTR)
            if not name:
                continue
            try:
                match = c.wstring_at(name).startswith(TITLE)
            finally:
                c.windll.oleaut32.SysFreeString(name)
            if match:
                if activate:
                    selection = query(tab, 16, c.c_int(10010))  # SelectionItem
                    if not selection:
                        continue
                    restore(hwnd)
                    call(selection, 3)  # Select
                return True
    return False


def restore(hwnd):
    if user.IsIconic(hwnd):
        user.ShowWindowAsync(hwnd, 9)  # SW_RESTORE
    user.SetForegroundWindow(hwnd)


def focus_existing(candidates=None, counts=None):
    if candidates is None:
        candidates = windows()
    for hwnd, active in candidates:
        if active:
            restore(hwnd)
            return True
    for hwnd, _ in candidates:
        try:
            if find_tab(hwnd, True, counts):
                return True
        except OSError:
            # The browser may have closed a window while we were enumerating.
            continue
    return False


def restore_session(exe):
    # Passing the app URL on the command line would append it even when
    # Chrome is about to restore that very same tab.
    try:
        subprocess.Popen([str(exe)])
    except OSError:
        return False
    deadline = time.monotonic() + 15
    previous = {}
    stable_since = None
    while time.monotonic() < deadline:
        candidates = windows(chrome_only=True)
        counts = {}
        if focus_existing(candidates, counts):
            return True
        # The window may appear before its tabs, or more windows may follow.
        # Don't count an unavailable tab strip as an empty restored session.
        now = time.monotonic()
        if not counts or len(counts) != len(candidates):
            stable_since = None
        elif counts != previous or stable_since is None:
            stable_since = now
        elif now - stable_since >= 2:
            return False
        previous = counts
        time.sleep(.2)
    return False


def open_once(open_new):
    with launch_lock() as acquired:
        if not acquired or focus_existing():
            return
        if not windows(chrome_only=True):
            exe = default_chrome()
            if exe and restore_session(exe):
                return
        open_new()
        # Keep rapid repeat clicks from racing the first page's title.
        deadline = time.monotonic() + 4
        while time.monotonic() < deadline:
            if any(active for _, active in windows()):
                break
            time.sleep(.1)
