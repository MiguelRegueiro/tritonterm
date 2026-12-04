#!/usr/bin/python3 -I
"""Extend elio's GIO lookup with Android ACTION_VIEW handlers."""

import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import tempfile
import time
import uuid


ROOT = Path(os.path.abspath(__file__)).parent.parent
GIO = "/usr/bin/gio"
MIME = re.compile(r"[a-zA-Z0-9][a-zA-Z0-9.+_-]*/[a-zA-Z0-9][a-zA-Z0-9.+_-]*")


def request(payload, timeout):
    directory = ROOT / "requests"
    token = uuid.uuid4().hex
    pending = directory / (token + ".pending")
    incoming = directory / (token + ".request")
    reply = directory / (token + ".reply")
    try:
        with pending.open("x", encoding="utf-8") as stream:
            json.dump(payload, stream)
        pending.replace(incoming)
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                return json.loads(reply.read_text(encoding="utf-8"))
            except FileNotFoundError:
                time.sleep(0.025)
    except (OSError, ValueError):
        pass
    finally:
        for path in (pending, incoming, reply):
            path.unlink(missing_ok=True)
    return {}


def desktop_ids(mime, apps):
    directory = ROOT / "applications"
    for app in apps:
        component = app["component"]
        encoded = component.encode("utf-8").hex()
        key = hashlib.sha256(f"{component}:{mime}".encode()).hexdigest()[:32]
        desktop_id = f"tritonterm-android-{key}.desktop"
        # A foreign app label occupies one .desktop line.
        label = " ".join(app["label"].split()).replace("\\", "")
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=directory, delete=False) as entry:
            temporary = Path(entry.name)
            entry.write(
                f"[Desktop Entry]\nType=Application\nName={label} (Android)\n"
                f"Exec=/usr/bin/python3 -I {ROOT}/bin/gio --tritonterm-open {encoded} {mime} %f\n"
                f"MimeType={mime};\nTerminal=false\n"
            )
        try:
            temporary.replace(directory / desktop_id)
        finally:
            temporary.unlink(missing_ok=True)
        yield desktop_id


def list_apps(mime):
    try:
        gio = subprocess.run(
            [GIO, "mime", mime], capture_output=True, timeout=1,
            env=dict(os.environ, LC_ALL="C.UTF-8"),
        )
    except (OSError, subprocess.TimeoutExpired):
        return 1
    sys.stdout.buffer.write(gio.stdout)
    if gio.returncode:
        sys.stderr.buffer.write(gio.stderr)
        return gio.returncode
    try:
        apps = request({"op": "list", "mime": mime}, 1.25).get("apps", [])
        ids = list(desktop_ids(mime, apps))
    except (OSError, TypeError, KeyError, ValueError):
        return 0
    if ids:
        if gio.stdout and not gio.stdout.endswith(b"\n"):
            sys.stdout.buffer.write(b"\n")
        # elio reads the tab-indented IDs from all sections in output order.
        sys.stdout.buffer.write(("Registered applications:\n\t" + "\n\t".join(ids) + "\n").encode())
    return 0


def open_file(component, mime, filename):
    try:
        selected = Path(filename)
        path = selected.resolve(strict=True)
        fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        try:
            if not stat.S_ISREG(os.fstat(fd).st_mode):
                return 1
        finally:
            os.close(fd)
        result = request({
            "op": "open", "mime": mime, "path": str(path), "name": selected.name,
            "component": bytes.fromhex(component).decode("utf-8"),
        }, 4)
        return 0 if result.get("ok") else 1
    except (OSError, ValueError, RuntimeError):
        return 1


if __name__ == "__main__":
    args = sys.argv[1:]
    if args == ["--tritonterm-open-with-probe"]:
        sys.exit(0)
    if len(args) == 4 and args[0] == "--tritonterm-open" and MIME.fullmatch(args[2]):
        sys.exit(open_file(*args[1:]))
    if len(args) == 2 and args[0] == "mime" and MIME.fullmatch(args[1]):
        sys.exit(list_apps(args[1]))
    os.execv(GIO, [GIO, *args])
