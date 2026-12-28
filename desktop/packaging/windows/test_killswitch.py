"""The kill switch step by step. It cuts the network of the machine: run it only in a throwaway VM."""
from killswitch_lab import *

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
