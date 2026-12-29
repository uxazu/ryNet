"""The installed app with its window and its service. It cuts the network of the machine: run it only in a throwaway VM."""
import ctypes, glob
from ctypes import wintypes as w

from killswitch_lab import *
from PIL import ImageGrab

os.makedirs("shots", exist_ok=True)
DATA = os.path.join(os.environ["APPDATA"], "rynet")
APP = os.path.join(os.environ["LOCALAPPDATA"], "Programs", "ryNet", "rynet.exe")
INSTALLED = os.path.join(os.environ["ProgramFiles"], "ryNet", "rynet-core.exe")
user32 = ctypes.windll.user32
user32.SetProcessDPIAware()


def window():
    found = []

    @ctypes.WINFUNCTYPE(w.BOOL, w.HWND, w.LPARAM)
    def each(h, _):
        pid = w.DWORD()
        user32.GetWindowThreadProcessId(h, ctypes.byref(pid))
        r = w.RECT()
        user32.GetWindowRect(h, ctypes.byref(r))
        if app and pid.value == app.pid and user32.IsWindowVisible(h) and r.right - r.left > 300:
            found.append((h, r))
        return True
    user32.EnumWindows(each, 0)
    return found[0] if found else (None, None)


def shot(name):
    h, r = window()
    if h:
        user32.SetWindowPos(h, 0, 0, 0, 0, 0, 1)
        user32.SetForegroundWindow(h)
        time.sleep(0.6)
        r = window()[1]
        ImageGrab.grab((r.left, r.top, r.right, r.bottom)).save(f"shots/{name}.png")
        print("  window", name, r.right - r.left, r.bottom - r.top, flush=True)
    else:
        print("  no window for", name, flush=True)


def click(fx, fy):
    h, _ = window()
    r, p = w.RECT(), w.POINT()
    user32.GetClientRect(h, ctypes.byref(r))
    user32.ClientToScreen(h, ctypes.byref(p))
    user32.SetCursorPos(int(p.x + r.right * fx), int(p.y + r.bottom * fy))
    time.sleep(0.2)
    user32.mouse_event(2, 0, 0, 0, 0)
    time.sleep(0.08)
    user32.mouse_event(4, 0, 0, 0, 0)


def run(*args):
    return subprocess.Popen([APP, *args])


def kill(name):
    subprocess.run(["taskkill", "/F", "/IM", name], capture_output=True)


def until(what, limit=30):
    end = time.time() + limit
    while time.time() < end:
        if what():
            return True
        time.sleep(0.5)
    return False


def online():
    return curl("-4", "https://example.com/")


def direct():
    return curl("--interface", ME, "https://1.1.1.1/")


app = None
CORE = INSTALLED
dead_man(480)
try:
    setup = glob.glob(os.path.join(sys.argv[1], "*setup.exe"))[0]
    r = subprocess.run([setup, "/VERYSILENT", "/SUPPRESSMSGBOXES", "/CURRENTUSER", "/NORESTART"], timeout=120)
    check("installer", r.returncode == 0 and os.path.exists(APP), str(r.returncode))
    r = subprocess.run([os.path.join(os.path.dirname(APP), "rynet-core.exe"), "--install", "--client", APP], timeout=60)
    check("service installed", r.returncode == 0 and os.path.exists(INSTALLED), str(r.returncode))
    os.makedirs(os.path.join(DATA, "subs"), exist_ok=True)
    sub = {"id": "test", "url": "https://example.com/sub", "title": "test", "updated": int(time.time())}
    settings = {"sub": "test", "profile": "t", "connMode": "tun", "routingMode": "global", "userRules": "PROCESS-NAME,python.exe,DIRECT",
                "autoUpdate": False, "updateCheck": False, "language": "ru",
                # The server is on this machine and has no internet itself until the vpn is up.
                "pingUrl": f"http://{ME}:{WEB}/", "dnsServers": "https://1.1.1.1/dns-query"}
    with open(os.path.join(DATA, "desktop.json"), "w") as f:
        json.dump({"subs": [sub], "settings": settings}, f)
    with open(os.path.join(DATA, "subs", "test.txt"), "w") as f:
        f.write(f"socks://{ME}:{SOCKS}#t")
    check("before: the network works", online() and direct())

    app = run()
    started = time.time()
    check("app opened: the internet closes by itself", until(lambda: not direct(), 30), f"{time.time() - started:.1f}s")
    time.sleep(3)
    closed("app opened, vpn off")
    shot("1-closed")
    mark = time.time()
    time.sleep(3)
    check("app opened: no leaks", not [t for t in leaks if t > mark])

    app.kill()
    app.wait()
    time.sleep(3)
    closed("window killed")

    mark = time.time()
    app = run("--autostart")
    check("app connects by itself: sites open", until(online, 60))
    user32.ShowWindow(window()[0] or 0, 5)
    app2 = run()
    time.sleep(4)
    shot("2-connected")
    kill("rynet-core.exe")
    time.sleep(0.3)
    check("core and service killed: closed", not direct())
    back = until(online, 40)
    check("core killed: the app connects again", back)
    if not back:
        for args in (["curl.exe", "-4", "-sv", "-m", "6", "-o", "NUL", "https://example.com/"], ["curl.exe", "-sv", "-m", "6", "-o", "NUL", "https://1.1.1.1/"],
                     ["nslookup", "-timeout=3", "example.com"], ["nslookup", "-timeout=3", "example.com", "1.1.1.1"], ["ipconfig", "/displaydns"],
                     ["route", "print", "-4"], ["netsh", "interface", "ipv4", "show", "interfaces"], ["ipconfig", "/flushdns"]):
            r = subprocess.run(args, capture_output=True, text=True, errors="replace", timeout=40)
            print("##", args, r.returncode, (r.stdout + r.stderr)[-2500:], flush=True)
        print("  after a flush of the names:", online(), flush=True)
    check("no leaks through all of it", not [t for t in leaks if t > mark], str(len([t for t in leaks if t > mark])))
    shot("3-again")

    app.kill()
    app.wait()
    time.sleep(3)
    app = run()
    time.sleep(8)
    shot("4-before")
    if window()[0]:
        x, y = 0.12, 0.641
        click(x, y)
        time.sleep(1)
        shot("4-sure")
        check("switch: a press only asks", not direct())
        user32.keybd_event(13, 0, 0, 0)
        user32.keybd_event(13, 0, 2, 0)
        check("switch: the answer opens the internet", until(direct, 15))
        time.sleep(1)
        shot("5-open")
        app.kill()
        app.wait()
        time.sleep(2)
        app = run()
        check("switch: on again after a restart of the app", until(lambda: not direct(), 30))
        time.sleep(3)
        shot("6-closed-again")
    app.kill()
    app.wait()
    time.sleep(2)
    closed("app gone")
    # Only a removal gives the network back.
    uninstall = glob.glob(os.path.join(os.path.dirname(APP), "unins*.exe"))[0]
    subprocess.run([uninstall, "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART"], timeout=120)
    check("uninstalled: the network is open", until(direct, 30))
finally:
    if app:
        app.kill()
    for exe in glob.glob(os.path.join(os.environ["ProgramFiles"], "ryNet", "rynet-core.exe")) + glob.glob(os.path.join(os.path.dirname(APP), "rynet-core.exe")):
        subprocess.run([exe, "--unblock"], timeout=30, stdin=subprocess.DEVNULL)
    probe.kill()
    for log in ("core.log", "service.log"):
        for p in (os.path.join(DATA, log), os.path.join(os.environ["ProgramFiles"], "ryNet", log)):
            if os.path.exists(p):
                print("==", p)
                print("\n".join(x for x in open(p, encoding="utf8", errors="replace").read().splitlines()[-400:] if "DEBUG" not in x)[-6000:])

sys.exit(f"{len(failed)} failed: {failed}" if failed else 0)
