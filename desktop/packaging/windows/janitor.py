"""Watches a network test from outside. A test that hangs with the network closed cuts the machine from its owner:
after the given time everything of ryNet is stopped and its firewall rules are deleted directly, without its help.

usage: python janitor.py <seconds> <folder with rynet-core.exe> <log>
"""
import ctypes, os, subprocess, sys, time

if os.environ.get("CI") != "true":
    sys.exit("refusing to run outside of a CI virtual machine")

time.sleep(float(sys.argv[1]))
log = open(sys.argv[3], "a", encoding="utf8", errors="replace", buffering=1)


def run(*args):
    log.write(f"{time.strftime('%X')} {' '.join(args)}\n")
    try:
        r = subprocess.run(args, capture_output=True, text=True, errors="replace", timeout=40, stdin=subprocess.DEVNULL)
        log.write(f"  -> {r.returncode} {(r.stdout + r.stderr).strip()[-3000:]}\n")
    except Exception as e:
        log.write(f"  -> {e!r}\n")


def delete_rules():
    wfp, h, n = ctypes.WinDLL("fwpuclnt.dll"), ctypes.c_void_p(), 0
    code = wfp.FwpmEngineOpen0(None, 10, None, None, ctypes.byref(h))

    def key(v):
        b = v.to_bytes(16, "big")
        return ctypes.create_string_buffer(b[3::-1] + b[5:3:-1] + b[7:5:-1] + b[8:], 16)
    if code == 0:
        n = sum(wfp.FwpmFilterDeleteByKey0(h, key(0x52c17f0e8a444b7d9d3b6b1f0c5b0000 + i)) == 0 for i in range(128))
        wfp.FwpmSubLayerDeleteByKey0(h, key(0x52c17f0e8a444b7d9d3b6b1f0c5ae001))
        wfp.FwpmEngineClose0(h)
    log.write(f"{time.strftime('%X')} engine {code & 0xffffffff:#x}, {n} rules deleted\n")


log.write("the test takes too long\n")
run("tasklist", "/v", "/fi", "imagename eq python.exe")
for exe in ("rynet.exe", "rynet-core.exe", "leakprobe.exe"):
    run("taskkill", "/F", "/IM", exe)
run("sc", "query", "BFE")
run("powershell", "-NoProfile", "-c", "Start-Service BFE; Start-Service mpssvc, IKEEXT, Dhcp, Dnscache; Get-Service BFE, mpssvc, Dhcp, Dnscache")
delete_rules()
run(os.path.join(sys.argv[2], "rynet-core.exe"), "--unblock")
delete_rules()
run("netsh", "interface", "ipv6", "delete", "route", "::/0", "Ethernet")
run("powershell", "-NoProfile", "-c", "Get-NetAdapter -IncludeHidden | ft Name,Status,ifIndex; Get-NetAdapter | Enable-NetAdapter -Confirm:$false; Get-NetRoute -DestinationPrefix 0.0.0.0/0,::/0 | ft")
run("curl.exe", "-sS", "-m", "8", "-o", "NUL", "-w", "%{http_code}", "https://github.com/")
run("powershell", "-NoProfile", "-c", "Get-CimInstance Win32_Process -Filter \"name='python.exe'\" | Where-Object CommandLine -match 'test_' | ForEach-Object { Stop-Process -Id $_.ProcessId -Force }")
