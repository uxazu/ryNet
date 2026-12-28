#!/usr/bin/env python3
import gzip, hashlib, io, os, sys, tarfile, time
from pathlib import Path

binary, arch, version, out = sys.argv[1], sys.argv[2], sys.argv[3], Path(sys.argv[4])
root = Path(__file__).resolve().parent / "files"
now = int(time.time())
DESC = "ryNet Router: Mihomo-compatible rules, groups and subscriptions on a TUN gateway"
DEPENDS = ["kmod-tun", "ip-full"]

POSTINST = """#!/bin/sh
[ -n "$IPKG_INSTROOT" ] && exit 0
if [ -f /etc/uci-defaults/90-rynet ]; then sh /etc/uci-defaults/90-rynet && rm -f /etc/uci-defaults/90-rynet; fi
/etc/init.d/firewall reload >/dev/null 2>&1
/etc/init.d/rynet enable
if /etc/init.d/rynet running; then /etc/init.d/rynet restart; else /etc/init.d/rynet start; fi
[ "$(uci -q get rynet.main.enabled)" = 1 ] && echo "ryNet panel: http://$(uci -q get rynet.main.address)"
exit 0
"""
PRERM = """#!/bin/sh
[ -n "$IPKG_INSTROOT" ] && exit 0
/etc/init.d/rynet stop >/dev/null 2>&1
/etc/init.d/rynet disable
uci -q delete firewall.rynet; uci -q delete firewall.rynet_lan; uci -q commit firewall
/etc/init.d/firewall reload >/dev/null 2>&1
exit 0
"""


def entries():
    dirs = set()
    files = []
    for p in sorted(root.rglob("*")):
        rel = p.relative_to(root).as_posix()
        if p.is_dir():
            continue
        mode = 0o755 if os.access(p, os.X_OK) or "/init.d/" in "/" + rel or rel.startswith("usr/libexec") else 0o644
        files.append((rel, p.read_bytes(), mode))
    files.append(("usr/bin/rynet-router", Path(binary).read_bytes(), 0o755))
    for rel, _, _ in files:
        parts = rel.split("/")[:-1]
        for i in range(1, len(parts) + 1):
            dirs.add("/".join(parts[:i]))
    return sorted(dirs), files


def tar_bytes(members, gz=True):
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w:gz" if gz else "w", format=tarfile.GNU_FORMAT) as t:
        for name, data, mode in members:
            i = tarfile.TarInfo(name)
            i.mtime, i.uid, i.gid, i.uname, i.gname, i.mode = now, 0, 0, "root", "root", mode
            if data is None:
                i.type = tarfile.DIRTYPE
                t.addfile(i)
            else:
                i.size = len(data)
                t.addfile(i, io.BytesIO(data))
    return buf.getvalue()


dirs, files = entries()
out.mkdir(parents=True, exist_ok=True)
data = tar_bytes([("./", None, 0o755)] + [("./" + d + "/", None, 0o700 if d == "etc/rynet" else 0o755) for d in dirs]
                 + [("./" + f, b, m) for f, b, m in files])
control = f"""Package: rynet
Version: {version}
Depends: libc, {", ".join(DEPENDS)}
Source: https://github.com/yzewe/ryNet
License: GPL-3.0-or-later
Section: net
Architecture: {arch}
Installed-Size: {sum(len(b) for _, b, _ in files)}
Description: {DESC}
"""
ctrl = tar_bytes([("./", None, 0o755), ("./control", control.encode(), 0o644), ("./conffiles", b"/etc/config/rynet\n", 0o644),
                  ("./postinst", POSTINST.encode(), 0o755), ("./prerm", PRERM.encode(), 0o755)])
ipk = tar_bytes([("./debian-binary", b"2.0\n", 0o644), ("./data.tar.gz", data, 0o644), ("./control.tar.gz", ctrl, 0o644)])
(out / f"rynet_{version}_{arch}.ipk").write_bytes(ipk)

apk_version = version.replace("-", "-r") if "-r" not in version else version


def stream(members, last):
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w", format=tarfile.PAX_FORMAT) as t:
        for name, data, mode in members:
            i = tarfile.TarInfo(name)
            i.mtime, i.uid, i.gid, i.uname, i.gname, i.mode = now, 0, 0, "root", "root", mode
            if data is None:
                i.type = tarfile.DIRTYPE
                t.addfile(i)
            else:
                i.size = len(data)
                i.pax_headers = {"APK-TOOLS.checksum.SHA1": hashlib.sha1(data).hexdigest()}
                t.addfile(i, io.BytesIO(data))
        end = t.offset
    raw = buf.getvalue()[:end] + (b"\0" * 1024 if last else b"")
    return gzip.compress(raw, 9, mtime=0)


mode_of = lambda d: 0o700 if d == "etc/rynet" else 0o755
body = stream([(d, None, mode_of(d)) for d in dirs] + files, True)
info = "".join(f"{k} = {v}\n" for k, v in [
    ("pkgname", "rynet"), ("pkgver", apk_version), ("pkgdesc", DESC), ("url", "https://github.com/yzewe/ryNet"), ("builddate", now),
    ("size", sum(len(b) for _, b, _ in files)), ("arch", arch), ("origin", "rynet"), ("license", "GPL-3.0-or-later"),
    *[("depend", d) for d in DEPENDS], ("datahash", hashlib.sha256(body).hexdigest())])
head = stream([(".PKGINFO", info.encode(), 0o644), (".post-install", POSTINST.encode(), 0o755), (".post-upgrade", POSTINST.encode(), 0o755),
               (".pre-deinstall", PRERM.encode(), 0o755)], False)
(out / f"rynet-{apk_version}_{arch}.apk").write_bytes(head + body)
print(arch, "ipk", len(ipk), "apk", len(head + body))
