#!/usr/bin/env python3
import hashlib, io, json, sys, tarfile, time
from pathlib import Path

out, tag, entry, files = Path(sys.argv[1]), sys.argv[2], sys.argv[3], [a.split("=", 1) for a in sys.argv[4:]]


def add(t, n, data=None, m=0o644):
    i = tarfile.TarInfo(n)
    i.mtime = int(time.time())
    i.mode = m
    if data is None:
        i.type = tarfile.DIRTYPE
        t.addfile(i)
        return
    if not isinstance(data, bytes):
        data = json.dumps(data, separators=(",", ":")).encode()
    i.size = len(data)
    t.addfile(i, io.BytesIO(data))


MACHINES = {183: "arm64", 62: "amd64"}
arch = {MACHINES[Path(p).read_bytes()[18]] for _, p in files}
assert len(arch) == 1, "files of different machines"
arch = arch.pop()
layer = io.BytesIO()
with tarfile.open(fileobj=layer, mode="w", format=tarfile.USTAR_FORMAT) as t:
    for n in ("etc", "dev", "proc", "sys", "tmp", "run", "data"):
        add(t, n, None, 0o755)
    for n, p in files:
        b = Path(p).read_bytes()
        assert b[:4] == b"\x7fELF" and b[19] == 0, n
        add(t, n, b, 0o755)
layer = layer.getvalue()
ident = hashlib.sha256(layer).hexdigest()
cfg = {"User": "0:0", "Env": ["PATH=/", "HOME=/tmp"], "Entrypoint": [entry], "WorkingDir": "/", "Cmd": ["--offload", "down"]}
created = "2026-12-18T13:00:00Z"
meta = {"architecture": arch, "os": "linux", "config": cfg, "created": created,
        "rootfs": {"type": "layers", "diff_ids": ["sha256:" + ident]}, "history": [{"created": created, "created_by": "rynet-router deploy"}]}
data = json.dumps(meta, separators=(",", ":")).encode()
conf = hashlib.sha256(data).hexdigest() + ".json"
name, ver = tag.split(":")
with tarfile.open(out, "w", format=tarfile.USTAR_FORMAT) as t:
    add(t, ident, None, 0o755)
    add(t, ident + "/VERSION", b"1.0")
    add(t, ident + "/json", dict(id=ident, created=created, os="linux", architecture=arch, config=cfg, container_config=cfg))
    add(t, ident + "/layer.tar", layer)
    add(t, conf, data)
    add(t, "manifest.json", [{"Config": conf, "RepoTags": [tag], "Layers": [ident + "/layer.tar"]}])
    add(t, "repositories", {name: {ver: ident}})
print(out, out.stat().st_size)
