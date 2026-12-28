"""The strict kill switch in the worst conditions. It cuts the network of the machine: run it only in a throwaway VM.

What really leaves the network card is recorded, and every packet is looked at afterwards.
"""
import ctypes, random
from collections import Counter
from ctypes import wintypes as w

from killswitch_lab import *

TMP = tempfile.gettempdir()
quiet, tears, sixes, opened = [], [], [], []
SIX = socket.inet_pton(socket.AF_INET6, "2001:db8:1::1")


def sh(cmd, limit=60):
    r = subprocess.run(["powershell", "-NoProfile", "-c", cmd], capture_output=True, text=True, errors="replace", timeout=limit)
    return r.returncode == 0, (r.stdout + r.stderr).strip()


# ---- noise: everything a computer may send past the vpn, without a pause

NOISE_CODE = """
import socket, struct, sys, time
me, kind = sys.argv[1], sys.argv[2]
query = b"\\x12\\x34\\1\\0\\0\\1\\0\\0\\0\\0\\0\\0\\7example\\3com\\0\\0\\1\\0\\1"
def tcp(source):
    socket.create_connection(("1.1.1.1", 443), 1, source).close()
def udp(host, port, data, source):
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.bind((source, 0)); s.settimeout(1); s.sendto(data, (host, port)); s.recv(500)
def six(kind):
    s = socket.socket(socket.AF_INET6, kind)
    s.settimeout(0.3); s.bind(("2001:db8:1::1", 0)); s.connect(("2606:4700:4700::1111", 443)); s.send(b"x" * 33)
    raise OSError
jobs = {
    "bound-tcp": lambda: tcp((me, 0)),
    "bound-dns": lambda: udp("8.8.8.8", 53, query, me),
    "bound-udp": lambda: udp("1.1.1.1", 443, b"x" * 40, me),
    "bound-six-udp": lambda: six(socket.SOCK_DGRAM),
    "bound-six-tcp": lambda: six(socket.SOCK_STREAM),
    "free-tcp": lambda: tcp(None),
    "free-dns": lambda: udp("9.9.9.9", 53, query, "0.0.0.0"),
}
while True:
    try:
        jobs[kind]()
        print(time.time(), flush=True)
    except OSError:
        pass
    time.sleep(0.03)
"""
heard = {}


def listen(kind):
    p = subprocess.Popen([PROBE, "-c", NOISE_CODE, ME, kind], stdout=subprocess.PIPE, text=True)
    heard[kind] = []
    threading.Thread(target=lambda: [heard[kind].append(float(line)) for line in p.stdout], daemon=True).start()
    return p


def system_noise(stop):
    while not stop.is_set():
        for cmd in (["ping", "-n", "1", "-w", "300", "1.1.1.1"], ["nslookup", "-timeout=1", "-retry=1", "example.org", "8.8.8.8"],
                    ["curl.exe", "-s", "-m", "1", "-o", "NUL", "http://1.0.0.1/"]):
            subprocess.run(cmd, capture_output=True)


def silence(name, seconds=2.0):
    """There is no vpn here: not a single packet may leave for the internet."""
    start = time.time()
    time.sleep(seconds)
    end = time.time()
    quiet.append((name, start, end))
    got = {k: n for k, v in heard.items() if (n := len([t for t in v if start < t < end]))}
    check(f"{name}: nothing gets through", not got, str(got or ""))


def bound(name, since):
    got = {k: n for k in heard if k.startswith("bound") and (n := len([t for t in heard[k] if t > since]))}
    check(f"{name}: nothing goes past the vpn", not got, str(got or ""))


# ---- the firewall, as another program with the administrator's rights sees it

class GUID(ctypes.Structure):
    _fields_ = [("a", w.DWORD), ("b", w.WORD), ("c", w.WORD), ("d", ctypes.c_ubyte * 8)]

    @staticmethod
    def of(v):
        b = v.to_bytes(16, "big")
        return GUID(int.from_bytes(b[:4], "big"), int.from_bytes(b[4:6], "big"), int.from_bytes(b[6:8], "big"), (ctypes.c_ubyte * 8)(*b[8:]))


class Value(ctypes.Structure):
    _fields_ = [("type", ctypes.c_int), ("v", ctypes.c_uint64)]


class Names(ctypes.Structure):
    _fields_ = [("name", w.LPWSTR), ("text", w.LPWSTR)]


class Blob(ctypes.Structure):
    _fields_ = [("size", w.DWORD), ("data", ctypes.c_void_p)]


class Condition(ctypes.Structure):
    _fields_ = [("field", GUID), ("match", ctypes.c_int), ("value", Value)]


class Action(ctypes.Structure):
    _fields_ = [("type", w.DWORD), ("key", GUID)]


class Context(ctypes.Union):
    _fields_ = [("raw", ctypes.c_uint64), ("key", GUID)]


class Filter(ctypes.Structure):
    _fields_ = [("key", GUID), ("names", Names), ("flags", w.DWORD), ("provider", ctypes.c_void_p), ("data", Blob), ("layer", GUID),
                ("sublayer", GUID), ("weight", Value), ("count", w.DWORD), ("conditions", ctypes.POINTER(Condition)), ("action", Action),
                ("context", Context), ("reserved", ctypes.c_void_p), ("id", ctypes.c_uint64), ("effective", Value)]


class Sublayer(ctypes.Structure):
    _fields_ = [("key", GUID), ("names", Names), ("flags", w.DWORD), ("provider", ctypes.c_void_p), ("data", Blob), ("weight", w.WORD)]


wfp = ctypes.WinDLL("fwpuclnt.dll")
FILTERS = 0x52c17f0e8a444b7d9d3b6b1f0c5b0000
CONNECT4 = 0xc38d57d105a74c33904f7fbceee60e82


def firewall():
    h = w.HANDLE()
    code = wfp.FwpmEngineOpen0(None, 10, None, None, ctypes.byref(h))
    assert code == 0, hex(code & 0xffffffff)
    return h


def remove_filters():
    h = firewall()
    n = sum(wfp.FwpmFilterDeleteByKey0(h, ctypes.byref(GUID.of(FILTERS + i))) == 0 for i in range(128))
    wfp.FwpmEngineClose0(h)
    return n


def count_filters():
    h, n = firewall(), 0
    for i in range(128):
        p = ctypes.c_void_p()
        n += wfp.FwpmFilterGetByKey0(h, ctypes.byref(GUID.of(FILTERS + i)), ctypes.byref(p)) == 0
    wfp.FwpmEngineClose0(h)
    return n


def swap_filter():
    h = firewall()
    try:
        for i in range(128):
            key, p = GUID.of(FILTERS + i), ctypes.POINTER(Filter)()
            if wfp.FwpmFilterGetByKey0(h, ctypes.byref(key), ctypes.byref(p)) != 0:
                continue
            f = p.contents
            if bytes(f.layer) == bytes(GUID.of(CONNECT4)) and f.count == 0 and f.flags & 1:
                new = Filter(key=key, names=Names("rogue", None), flags=1, layer=f.layer, sublayer=f.sublayer)
                new.action.type = 0x1002
                a = wfp.FwpmFilterDeleteByKey0(h, ctypes.byref(key))
                b = wfp.FwpmFilterAdd0(h, ctypes.byref(new), None, None)
                return a == 0 and b == 0
        return False
    finally:
        wfp.FwpmEngineClose0(h)


def let_through(exe):
    """Another program puts its own rule above ours."""
    h = firewall()
    app = ctypes.c_void_p()
    wfp.FwpmGetAppIdFromFileName0(ctypes.c_wchar_p(exe), ctypes.byref(app))
    key = GUID.of(0xdeadbeef00004000800000000000 << 16)
    layer = Sublayer(key=key, names=Names("rogue", None), weight=0xffff)
    a = wfp.FwpmSubLayerAdd0(h, ctypes.byref(layer), None)
    c = Condition(GUID.of(0xd78e1e8786444ea59437d809ecefc971), 0, Value(12, app.value))
    f = Filter(names=Names("rogue", None), flags=8, layer=GUID.of(CONNECT4), sublayer=key, count=1, conditions=ctypes.pointer(c))
    f.action.type = 0x1002
    rule = ctypes.c_uint64()
    b = wfp.FwpmFilterAdd0(h, ctypes.byref(f), None, ctypes.byref(rule))
    print("  rogue rule:", hex(a & 0xffffffff), hex(b & 0xffffffff), flush=True)

    def undo():
        wfp.FwpmFilterDeleteById0(h, ctypes.c_uint64(rule.value))
        wfp.FwpmSubLayerDeleteByKey0(h, ctypes.byref(key))
        wfp.FwpmEngineClose0(h)
    return undo


# ---- the capture

def packets(file):
    data = open(file, "rb").read()
    at, scale = 0, 1e6
    while at + 12 <= len(data):
        kind, size = struct.unpack_from("<II", data, at)
        if size < 12:
            break
        if kind == 6:
            _, hi, lo, cap, _ = struct.unpack_from("<IIIII", data, at + 8)
            yield ((hi << 32) | lo) / scale, data[at + 28:at + 28 + cap]
        at += size


def public(ip):
    a = [int(x) for x in ip.split(".")]
    return not (a[0] in (0, 10, 127) or a[0] >= 224 or a[:2] == [192, 168] or a[:2] == [169, 254] or (a[0] == 172 and 16 <= a[1] < 32)
                or (a[0] == 100 and 64 <= a[1] < 128))


def judge(file):
    total, out = 0, {}
    for at, p in packets(file):
        total += 1
        if len(p) >= 54 and p[12:14] == b"\x86\xdd" and p[22:38] == SIX and p[38] >> 5 == 1:
            if p[20] == 6 and len(p) >= 74 and p[67] & 5 and struct.unpack_from('!H', p, 18)[0] <= (p[66] >> 4) * 4:
                tears.append('ipv6')
                continue
            sixes.append(at)
            if name := next((n for n, a, b in quiet if a < at < b), None):
                more = f" ports={struct.unpack_from('!HH', p, 54)} flags={p[67]:#x} size={struct.unpack_from('!H', p, 18)[0]}" if p[20] == 6 and len(p) >= 68 else ""
                out.setdefault(name, Counter())[f"ipv6 proto {p[20]} from {socket.inet_ntop(socket.AF_INET6, p[22:38])} to {socket.inet_ntop(socket.AF_INET6, p[38:54])}{more}"] += 1
            continue
        if len(p) < 34 or p[12:14] != b"\x08\0":
            continue
        ip = p[14:]
        head, proto, src, dst = (ip[0] & 15) * 4, ip[9], socket.inet_ntoa(ip[12:16]), socket.inet_ntoa(ip[16:20])
        if src != ME or not public(dst):
            continue
        name = next((n for n, a, b in quiet if a < at < b), None)
        if not name:
            continue
        what = {1: "icmp", 6: "tcp", 17: "udp"}.get(proto, str(proto))
        if proto in (6, 17) and len(ip) >= head + 4:
            sport, dport = struct.unpack_from("!HH", ip, head)
            if proto == 17 and (sport, dport) == (68, 67):
                continue
            what += f" {dst}:{dport}"
            if proto == 6 and len(ip) >= head + 14:
                flags, length = ip[head + 13], struct.unpack_from("!H", ip, 2)[0] - head - (ip[head + 12] >> 4) * 4
                # The system says goodbye to connections that have just been cut: no data, no new connection.
                if length <= 0 and flags & 5:
                    tears.append(what)
                    continue
                what += f" flags={flags:#x} data={length}"
        else:
            what += f" {dst}"
        out.setdefault(name, Counter())[what] += 1
    print("packets recorded", total, "goodbyes of cut connections", len(tears), flush=True)
    check("capture: it works", total > 100, str(total))
    check("capture: ipv6 packets were seen before the network was closed", any(t < closed_at for t in sixes))
    late = [t for t in sixes if t > closed_at + 1 and not any(a < t < b for a, b in opened)]
    check("capture: no ipv6 packet past the vpn at any time after that", not late, str(len(late)))
    for name, _, _ in quiet:
        check(f"capture, {name}: no packet for the internet", name not in out, str(dict(out.get(name, Counter()).most_common(6)) or ""))


# ---- the run

dead_man(480)
PART = sys.argv[2]

def fresh():
    core = Core()
    core.wait("ready")
    core.send(cmd="guard", on=True)
    core.wait("guard")
    return core


def container(*args):
    return subprocess.run(["docker", "exec", "box", "curl.exe", "-s", "-o", "NUL", "-m", "4", *args], capture_output=True, timeout=30).returncode == 0


_, about = sh("(Get-NetRoute -DestinationPrefix 0.0.0.0/0 | Sort-Object RouteMetric | Select-Object -First 1 | ForEach-Object { $_.NextHop + '|' + $_.InterfaceAlias })")
GATEWAY, NIC = about.split("|")
print("gateway", GATEWAY, "card", NIC)
if PART == "box":
    boxed = subprocess.run(["docker", "run", "-d", "--name", "box", "mcr.microsoft.com/windows/nanoserver:ltsc2022", "ping", "-t", "localhost"],
                           capture_output=True, text=True)
    print("container:", boxed.returncode, boxed.stderr[-300:])
# There is no IPv6 way out here, so a made-up one is enough to see whether the firewall lets a packet go.
sh(f"netsh interface ipv6 add address '{NIC}' 2001:db8:1::1/64; netsh interface ipv6 add route ::/0 '{NIC}' 2001:db8:1::2; "
   f"netsh interface ipv6 add neighbors '{NIC}' 2001:db8:1::2 02-00-00-00-00-01")
time.sleep(3)


def six():
    s = socket.socket(socket.AF_INET6, socket.SOCK_DGRAM)
    try:
        s.bind(("2001:db8:1::1", 0))
        s.sendto(b"x", ("2606:4700:4700::1111", 443))
        return True
    except OSError as e:
        print("  ipv6:", e.winerror, flush=True)
        return False


def talkers(count=12):
    """Connections from before the network is closed that always have something to send."""
    ends = []

    def talk(s):
        try:
            # A request whose headers never end: the server waits for the rest.
            s.sendall(b"GET / HTTP/1.1\r\nHost: 1.1.1.1\r\n")
            while True:
                s.sendall(b"X-A: b\r\n")
                time.sleep(0.1)
        except OSError:
            ends.append(time.time())
    for n in range(count):
        s = socket.create_connection((("1.1.1.1", "1.0.0.1")[n % 2], 80), 5)
        threading.Thread(target=talk, args=(s,), daemon=True).start()
    return ends


etl, pcap = os.path.join(TMP, "leak.etl"), os.path.join(TMP, "leak.pcapng")
stop = threading.Event()
noise = [listen(k) for k in ("bound-tcp", "bound-dns", "free-tcp", "free-dns", "bound-udp", "bound-six-udp", "bound-six-tcp")]
threading.Thread(target=system_noise, args=(stop,), daemon=True).start()
core = None
try:
    time.sleep(4)
    check("before: tcp and dns noise gets out", all(heard[k] for k in ("bound-tcp", "bound-dns", "free-tcp", "free-dns")), str({k: len(v) for k, v in heard.items()}))
    check("before: ipv6 packets go out", six())
    has_box = PART == "box" and container("https://1.1.1.1/")
    print("  container reaches the internet:", has_box, flush=True)
    print(sh(f"pktmon start --capture --comp nics --pkt-size 128 --file-size 400 --file-name '{etl}'")[1][-200:])

    time.sleep(2)
    ends = talkers()
    time.sleep(0.3)
    gone = len(ends)
    print("  open connections that keep sending:", 12 - gone, flush=True)
    core = fresh()
    closed_at = time.time()
    print("  filters:", count_filters(), flush=True)
    time.sleep(1.5)
    check("old connections are cut at once", gone < 12 and len(ends) == 12 and max(ends) < closed_at + 1, f"{gone} before, {len(ends)} of 12, {[round(t - closed_at, 2) for t in ends]}")
    silence("vpn off", 6)
    print("  vpn off, windows accepts an ipv6 packet:", six(), flush=True)
    if has_box:
        check("vpn off: a container has no way out", not container("https://1.1.1.1/"))

    since = time.time()
    check("connected", core.start(f"{ME}.sslip.io") is not None)
    check("connected: sites open", opens())
    if has_box:
        seen.clear()
        print("  container with the vpn:", container("https://1.1.1.1/"), "through the server:", "1.1.1.1" in seen, flush=True)

    if PART == "link":
        # Routes that pull traffic out of the tunnel, as a hostile router may hand out.
        sh(f"route add 1.1.1.1 mask 255.255.255.255 {GATEWAY} metric 1; route add 0.0.0.0 mask 192.0.0.0 {GATEWAY} metric 1; route add 8.0.0.0 mask 248.0.0.0 {GATEWAY} metric 1")
        time.sleep(1)
        mark = time.time()
        time.sleep(3)
        got = [k for k in ("bound-tcp", "bound-dns", "free-tcp") if [t for t in heard[k] if t > mark]]
        check("hostile routes: closed instead of leaking", not got, str(got))
        sh("route delete 1.1.1.1; route delete 0.0.0.0 mask 192.0.0.0; route delete 8.0.0.0")

        for n in range(4):
            LISTENING.clear()
            [drop(c) for c in list(CLIENTS)]
            time.sleep(random.uniform(0.2, 1.5))
            LISTENING.set()
            time.sleep(random.uniform(0.2, 1))
        bound("server comes and goes", since)

        ctypes.windll.ntdll.NtSuspendProcess(int(core.p._handle))
        time.sleep(0.5)
        silence("core frozen", 4)
        ctypes.windll.ntdll.NtResumeProcess(int(core.p._handle))
        check("core thawed: sites open", opens())
        bound("connected", since)

        print(sh("Disable-NetAdapter -Name ryNet* -Confirm:$false")[1][-200:])
        time.sleep(0.5)
        mark = time.time()
        time.sleep(3)
        bound("tunnel adapter switched off", mark)
        sh("Enable-NetAdapter -Name ryNet* -Confirm:$false")
        core.send(cmd="stop")
        check("disconnected", core.wait("stopped") is not None)
        time.sleep(1.5)
        silence("disconnected", 3)

        random.seed(7)
        for n in range(8):
            core.send(cmd="start", text=f"socks://{ME}:{SOCKS}#t", profile="t", tun=True, killSwitch=True, keep=True, mtu=1500,
                      options={"routingMode": "global", "userRules": "PROCESS-NAME,python.exe,DIRECT"})
            time.sleep(random.uniform(0, 3))
            core.p.kill()
            core.p.wait()
            time.sleep(1)
            silence(f"core killed {n + 1}", 1.5)
            core = fresh()
        unexpected = []
        while not core.events.empty():
            e = core.events.get()
            unexpected += [e] if e["ev"] == "error" else []
        check("no false alarm", not unexpected, str(unexpected))

        # The network card goes away and comes back while connected.
        core.start()
        sh(f"Restart-NetAdapter -Name '{NIC}' -Confirm:$false")
        mark = time.time()
        time.sleep(8)
        bound("network card restarted", mark)
        core.send(cmd="stop")
        core.wait("stopped")
        time.sleep(1.5)
        silence("network card restarted, vpn off", 2)

    if PART == "rules":
        # Another program takes the rules away.
        check("tampering: connected before", core.start() is not None)
        while not core.events.empty():
            core.events.get()
        begun, removed = time.time(), remove_filters()
        before = time.time()
        said = None
        while time.time() < before + 5 and not said:
            try:
                e = core.events.get(timeout=0.1)
                said = e if e["ev"] == "error" else None
            except queue.Empty:
                pass
        took = time.time() - before
        check("tampering: noticed", bool(said) and said.get("blocked") is True, f"{removed} filters removed in {before - begun:.2f}s, closed again {took:.2f}s later, {said}")
        time.sleep(1.5)
        print("  got out before that:", {k: len([t for t in v if begun < t < before + took + 1]) for k, v in heard.items()}, flush=True)
        opened.append((begun, before + took + 1))
        silence("after tampering", 3)

        # The same, but every rule seems to be in place: one of them lets everything through now.
        mark, swapped = time.time(), swap_filter()
        said = None
        while time.time() < mark + 8 and not said:
            try:
                e = core.events.get(timeout=0.1)
                said = e if e["ev"] == "error" else None
            except queue.Empty:
                pass
        took = time.time() - mark
        check("a swapped rule: noticed", swapped and bool(said), f"{swapped}, closed again in {took:.2f}s, {said}")
        time.sleep(1.5)
        print("  got out before that:", {k: len([t for t in v if mark < t]) for k, v in heard.items()}, flush=True)
        silence("after a swapped rule", 3)

        undo = let_through(PROBE)
        mark = time.time()
        time.sleep(5)
        through = {k: len([t for t in v if t > mark]) for k, v in heard.items()}
        said = []
        while not core.events.empty():
            e = core.events.get()
            said += [e] if e["ev"] == "error" else []
        check("a rogue rule above ours: no way out, or noticed", not any(through.values()) or bool(said), f"{through} {said}")
        undo()
        time.sleep(1.5)

    core.p.stdin.close()
    core.p.wait(20)
    silence("the app has quit", 3)

    if PART == "service":
        ok, out = sh("Stop-Service -Name BFE -Force -ErrorAction Stop", 90)
        print("  firewall service stopped:", ok, out[-300:], flush=True)
        if ok:
            time.sleep(1)
            silence("firewall service stopped", 3)
            print(sh("Start-Service BFE; Start-Service mpssvc", 90))
            time.sleep(2)
            print("  filters:", count_filters(), flush=True)
            silence("firewall service back", 3)

    print("  filters kept:", count_filters(), flush=True)
    core = fresh()
    core.send(cmd="guard", on=False)
    e = core.wait("guard")
    check("the manual button opens the network", bool(e) and e["blocked"] is False and opens(), str(e))
    opened.append((time.time() - 60, time.time() + 600))
    if has_box:
        core.start(None, False)
        print("  container with the vpn and no kill switch:", container("https://1.1.1.1/"), flush=True)
        core.send(cmd="stop")
        core.wait("stopped")
    core.p.stdin.close()
    core.p.wait(20)
finally:
    stop.set()
    [p.kill() for p in noise]
    subprocess.run([CORE, "--unblock"], timeout=30, stdin=subprocess.DEVNULL)
    probe.kill()

sh("pktmon stop")
print(sh(f"pktmon etl2pcap '{etl}' --out '{pcap}'")[1][-200:])
judge(pcap)
log = open(os.path.join(TMP, "core-test.log"), encoding="utf8", errors="replace").read().splitlines()
print("\n".join([x for x in log if "kill switch" in x or "ERROR" in x or "WARN" in x][-80:]))
sys.exit(f"{len(failed)} failed: {failed}" if failed else 0)
