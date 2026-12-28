"""End-to-end test of the Windows kill switch. It cuts the network of the machine: run it only in a throwaway VM.

usage: python test_killswitch.py <folder with rynet-core.exe and wintun.dll>
"""
import http.server, json, os, queue, shutil, socket, struct, subprocess, sys, tempfile, threading, time

if os.environ.get("CI") != "true":
    sys.exit("refusing to run outside of a CI virtual machine")

CORE = os.path.join(os.path.abspath(sys.argv[1]), "rynet-core.exe")
PROBE = os.path.join(os.path.dirname(sys.executable), "leakprobe.exe")
PROBE_CODE = """
import socket, sys, time
while True:
    try:
        socket.create_connection(("1.1.1.1", 443), 1, (sys.argv[1], 0)).close()
        print(time.time(), flush=True)
    except OSError:
        pass
    time.sleep(0.05)
"""
failed, seen, leaks = [], [], []


def check(name, ok, more=""):
    print(("PASS " if ok else "FAIL ") + name, more, flush=True)
    if not ok:
        failed.append(name)


def lan_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.connect(("1.1.1.1", 53))
    return s.getsockname()[0]


def pump(a, b):
    try:
        while data := a.recv(65536):
            b.sendall(data)
    except OSError:
        pass
    for s in (a, b):
        try:
            s.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass


def exact(s, n):
    data = b""
    while len(data) < n:
        part = s.recv(n - len(data))
        if not part:
            raise OSError("closed")
        data += part
    return data


LISTENING, CLIENTS = threading.Event(), []
LISTENING.set()


def drop(c):
    try:
        c.shutdown(socket.SHUT_RDWR)
    except OSError:
        pass


def socks(c):
    if not LISTENING.is_set():
        return c.close()
    CLIENTS.append(c)
    try:
        _, n = exact(c, 2)
        exact(c, n)
        c.sendall(b"\5\0")
        _, cmd, _, kind = exact(c, 4)
        if kind == 3:
            host = exact(c, exact(c, 1)[0]).decode()
        else:
            host = socket.inet_ntop(*((socket.AF_INET, exact(c, 4)) if kind == 1 else (socket.AF_INET6, exact(c, 16))))
        port = struct.unpack("!H", exact(c, 2))[0]
        if cmd != 1:
            return c.close()
        seen.append(host)
        up = socket.create_connection((host, port), 10)
        c.sendall(b"\5\0\0\1\0\0\0\0\0\0")
        threading.Thread(target=pump, args=(c, up), daemon=True).start()
        pump(up, c)
    except OSError:
        c.close()


def serve(listener):
    while True:
        c, _ = listener.accept()
        threading.Thread(target=socks, args=(c,), daemon=True).start()


class Page(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(204)
        self.end_headers()

    do_HEAD = do_GET

    def log_message(self, *_):
        pass


class Core:
    def __init__(self, log=None):
        env = dict(os.environ, RUST_LOG="info,rv=debug", RYNET_LANG="en")
        self.log = open(log or os.path.join(tempfile.gettempdir(), "core-test.log"), "ab")
        self.p = subprocess.Popen([CORE], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=self.log, env=env)
        self.events = queue.Queue()
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        for line in self.p.stdout:
            self.events.put(json.loads(line))

    def send(self, **cmd):
        self.p.stdin.write(json.dumps(cmd).encode() + b"\n")
        self.p.stdin.flush()

    def wait(self, *names, limit=40):
        until = time.time() + limit
        while time.time() < until:
            try:
                e = self.events.get(timeout=0.5)
            except queue.Empty:
                continue
            if e["ev"] in names:
                return e
            if e["ev"] in ("error", "retrying"):
                print("  core:", e, flush=True)
        return None

    def start(self, host=None, kill=True):
        self.send(cmd="start", text=f"socks://{host or ME}:{SOCKS}#t", profile="t", tun=True, killSwitch=kill, keep=True, mtu=1500,
                  options={"routingMode": "global", "dns": ["https://1.1.1.1/dns-query"], "pingUrl": f"http://{ME}:{WEB}/", "userRules": "PROCESS-NAME,python.exe,DIRECT"})
        return self.wait("started")


def curl(*args):
    r = subprocess.run(["curl.exe", "-s", "-o", "NUL", "-m", "4", *args], capture_output=True)
    return r.returncode == 0


def opens():
    until = time.time() + 25
    while time.time() < until:
        r = subprocess.run(["curl.exe", "-4", "-sSv", "-o", "NUL", "-m", "8", "https://example.com/"], capture_output=True, text=True, errors="replace")
        if r.returncode == 0:
            return True
        time.sleep(0.5)
    print("  curl:", r.returncode, r.stderr[-900:].replace("\n", "\n  "), flush=True)
    return False


def resolves(server):
    r = subprocess.run(["nslookup", "-timeout=2", "-retry=1", "example.com", server], capture_output=True, text=True, errors="replace")
    return "example.com" in r.stdout and r.stdout.count("Address") > 1


def closed(when, names=True):
    jobs = {
        "address": lambda: curl("https://1.1.1.1/"),
        "name": lambda: curl("https://example.com/"),
        "physical interface": lambda: curl("--interface", ME, "https://1.1.1.1/"),
        "public dns": lambda: resolves("8.8.8.8"),
        "network dns": lambda: resolves(DNS),
    }
    if not names:  # The core itself may answer from its cache.
        del jobs["public dns"], jobs["network dns"]
    got = {}
    threads = [threading.Thread(target=lambda k=k, f=f: got.__setitem__(k, f())) for k, f in jobs.items()]
    [t.start() for t in threads]
    [t.join() for t in threads]
    for k, through in got.items():
        check(f"{when}: no way out by {k}", not through)


def system_dns():
    out = subprocess.run(["powershell", "-NoProfile", "-c", "(Get-DnsClientServerAddress -AddressFamily IPv4).ServerAddresses"],
                         capture_output=True, text=True).stdout.split()
    return out[0]


def full_disk():
    vhd, script = os.path.join(tempfile.gettempdir(), "tiny.vhd"), os.path.join(tempfile.gettempdir(), "tiny.txt")
    with open(script, "w") as f:
        f.write(f'create vdisk file="{vhd}" maximum=64\nattach vdisk\ncreate partition primary\nformat fs=ntfs quick\nassign letter=V\n')
    print(subprocess.run(["diskpart", "/s", script], capture_output=True, text=True).stdout[-200:])
    for size in (1 << 20, 4096, 1):
        with open(rf"V:\fill{size}", "wb", buffering=0) as f:
            try:
                while f.write(b"x" * size) == size:
                    pass
            except OSError:
                pass
    return r"V:\core.log"


ME, DNS = lan_ip(), system_dns()
print("address", ME, "dns", DNS)
listener = socket.create_server((ME, 0))
SOCKS = listener.getsockname()[1]
threading.Thread(target=serve, args=(listener,), daemon=True).start()
web = http.server.ThreadingHTTPServer((ME, 0), Page)
WEB = web.server_port
threading.Thread(target=web.serve_forever, daemon=True).start()
shutil.copy(sys.executable, PROBE)
probe = subprocess.Popen([PROBE, "-c", PROBE_CODE, ME], stdout=subprocess.PIPE, text=True)
threading.Thread(target=lambda: [leaks.append(float(line)) for line in probe.stdout], daemon=True).start()

try:
    time.sleep(2)
    check("before: the network works", curl("https://example.com/"))
    check("before: the direct probe gets out", bool(leaks))
    old = socket.create_connection(("1.1.1.1", 80), 5)

    core = Core()
    check("first start: not blocked", core.wait("ready")["blocked"] is False)
    check("connected", core.start() is not None)
    since = time.time() + 0.5
    check("connected: sites open", opens())
    check("connected: through the server", bool(seen), str(seen[:3]))
    try:
        old.settimeout(3)
        old.sendall(b"GET / HTTP/1.0\r\nHost: 1.1.1.1\r\n\r\n")
        answered = bool(old.recv(1))
    except OSError:
        answered = False
    check("connected: a connection opened before the vpn is cut", not answered)

    core.p.kill()
    core.p.wait()
    time.sleep(1)
    closed("core killed")

    core = Core()
    check("new core: reports the block", core.wait("ready")["blocked"] is True)
    check("new core: reconnects", core.start() is not None)
    check("new core: sites open", opens())

    core.p.stdin.close()
    core.p.wait(20)
    closed("window gone")

    check("no direct connection while protected", not [t for t in leaks if t > since], f"{len([t for t in leaks if t > since])} leaked")

    core = Core()
    core.wait("ready")
    core.send(cmd="stop")
    core.wait("stopped")
    check("disconnect opens the network", opens())
    core.p.stdin.close()
    core.p.wait(20)

    # The strict mode: closed from the moment the app is open until it quits, unless the vpn is up.
    core = Core()
    core.wait("ready")
    core.send(cmd="guard", on=True)
    check("strict: closed before connecting", (core.wait("guard") or {}).get("blocked") is True)
    time.sleep(1)
    since = time.time()
    closed("strict, vpn off")
    check("strict: connects to a server known by name", core.start(f"{ME}.sslip.io", False) is not None)
    check("strict: sites open through the vpn", opens())
    LISTENING.clear()
    [drop(c) for c in list(CLIENTS)]
    time.sleep(1)
    closed("strict, server lost", names=False)
    LISTENING.set()
    check("strict: the server is back, sites open", opens())
    core.send(cmd="stop")
    core.wait("stopped")
    closed("strict, disconnected")
    check("strict: connects again", core.start(None, False) is not None)
    core.p.kill()
    core.p.wait()
    closed("strict, core killed")
    core = Core()
    core.wait("ready")
    core.send(cmd="guard", on=True)
    core.wait("guard")
    closed("strict, new core")
    late = [t for t in leaks if t > since]
    check("strict: no direct connection at all", not late, f"{len(late)} leaked")
    core.send(cmd="guard", on=False)
    core.send(cmd="stop")
    core.wait("stopped")
    check("strict: quitting the app opens the network", opens())
    core.p.stdin.close()
    core.p.wait(20)

    core = Core(full_disk())
    core.wait("ready")
    check("full disk: connected", core.start() is not None)
    for _ in range(5):
        curl("https://example.com/")
    check("full disk: the core is alive", core.p.poll() is None, f"exit {core.p.poll()}")
    core.p.kill()
    core.p.wait()
    check("--unblock succeeds", subprocess.run([CORE, "--unblock"], timeout=20).returncode == 0)
    time.sleep(1)
    check("--unblock opens the network", opens())
finally:
    subprocess.run([CORE, "--unblock"], timeout=20, stdin=subprocess.DEVNULL)
    probe.kill()

print("\n".join(open(os.path.join(tempfile.gettempdir(), "core-test.log"), encoding="utf8", errors="replace").read().splitlines()[-60:] + [x for x in open(os.path.join(tempfile.gettempdir(), "core-test.log"), encoding="utf8", errors="replace").read().splitlines() if "example.com" in x or "curl" in x][:60]))
sys.exit(f"{len(failed)} failed: {failed}" if failed else 0)
