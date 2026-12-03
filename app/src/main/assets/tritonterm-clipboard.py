#!/usr/bin/env python3
"""Bridge the guest's Wayland file clipboard to Android."""
from array import array
from collections import deque
import fcntl
import os
from pathlib import Path
import re
import select
import shutil
import signal
import socket
import stat
import struct
import sys
import time
from urllib.parse import unquote_to_bytes
import uuid

ROOT = Path("/tmp/tritonterm-clipboard")
MAX_BYTES = 256 * 1024 * 1024
MAX_ENTRIES = 4096
MAX_DEPTH = 48
MAX_ITEMS = 64
MAX_URI_BYTES = 1024 * 1024
URI_LIST = b"text/uri-list"


def snapshot(source, target, remaining, depth=0, parent_fd=None):
    remaining[1] -= 1
    if remaining[1] < 0 or depth > MAX_DEPTH:
        raise ValueError("Selection contains too many entries")
    # Open a directory or a regular file before copying. A symlink or special
    # file must not become an Android document.
    kind = os.stat(source, dir_fd=parent_fd, follow_symlinks=False).st_mode
    if stat.S_ISDIR(kind):
        fd = os.open(source, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW, dir_fd=parent_fd)
        try:
            target.mkdir()
            with os.scandir(fd) as children:
                for child in children:
                    snapshot(child.name, target / child.name, remaining, depth + 1, fd)
        finally:
            os.close(fd)
    elif stat.S_ISREG(kind):
        fd = os.open(source, os.O_RDONLY | os.O_NONBLOCK | os.O_NOFOLLOW, dir_fd=parent_fd)
        with os.fdopen(fd, "rb") as reader:
            if not stat.S_ISREG(os.fstat(reader.fileno()).st_mode):
                raise ValueError("Selection is not a regular file")
            with target.open("xb") as writer:
                while chunk := reader.read(1024 * 1024):
                    remaining[0] -= len(chunk)
                    if remaining[0] < 0:
                        raise ValueError("Selection exceeds 256 MiB")
                    writer.write(chunk)
    else:
        raise ValueError("Selection contains a symlink or special file")


def copy_items(arguments):
    if not 0 < len(arguments) <= MAX_ITEMS:
        return 2
    token = uuid.uuid4().hex
    pending = ROOT / (token + ".pending")
    ready = ROOT / (token + ".ready")
    reply = ROOT / (token + ".reply")
    submitted = False
    try:
        # Serialize snapshots from separate shells and leave room for clipboard
        # items retained briefly by the Android app.
        with (ROOT / "lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            for abandoned in ROOT.glob("*.pending"):
                shutil.rmtree(abandoned, ignore_errors=True)
            pending.mkdir(mode=0o700)
            remaining = [MAX_BYTES, MAX_ENTRIES]
            for index, value in enumerate(arguments):
                source = Path(value)
                if not source.is_absolute() or not source.name or ".." in source.parts:
                    return 2
                group = pending / str(index)
                group.mkdir()
                snapshot(source, group / source.name, remaining)
            pending.rename(ready)
            submitted = True
            for _ in range(100):
                if reply.exists():
                    submitted = reply.read_bytes() == b"ok"
                    return 0 if submitted else 1
                time.sleep(0.05)
            return 1
    except (OSError, ValueError):
        return 1
    finally:
        shutil.rmtree(pending, ignore_errors=True)
        if not submitted:
            shutil.rmtree(ready, ignore_errors=True)
        reply.unlink(missing_ok=True)


def local_paths(payload):
    paths = []
    for line in payload.splitlines():
        if not line or line.startswith(b"#"):
            continue
        if not line.startswith(b"file:///") or len(paths) >= MAX_ITEMS:
            raise ValueError("Expected a list of local file URIs")
        path = unquote_to_bytes(line[len(b"file://"):])
        if b"\0" in path:
            raise ValueError("Invalid file URI")
        paths.append(os.fsdecode(path))
    return paths


def current_selection():
    token = uuid.uuid4().hex
    pending = ROOT / (token + ".request")
    request = ROOT / (token + ".query")
    reply = ROOT / (token + ".reply")
    try:
        pending.touch(exist_ok=False)
        pending.rename(request)
        deadline = time.monotonic() + 1
        while time.monotonic() < deadline:
            if reply.exists():
                with reply.open("rb") as response:
                    batch = response.read(64)
                if not re.fullmatch(rb"[0-9a-f]{32}\.ready", batch):
                    return b""
                groups = list((ROOT / os.fsdecode(batch)).iterdir())
                if not 0 < len(groups) <= MAX_ITEMS:
                    return b""
                paths = []
                for index in range(len(groups)):
                    group = ROOT / os.fsdecode(batch) / str(index)
                    item, = group.iterdir()
                    paths.append(item.as_uri().encode("ascii") + b"\r\n")
                return b"".join(paths)
            time.sleep(0.02)
        return b""
    except (OSError, ValueError):
        return b""
    finally:
        pending.unlink(missing_ok=True)
        request.unlink(missing_ok=True)
        reply.unlink(missing_ok=True)


def words(*values):
    return struct.pack(f"={len(values)}I", *values)


def wire_string(value):
    return words(len(value) + 1) + value + b"\0" * (4 - len(value) % 4)


class ClipboardClient:
    """The Wayland display and ext-data-control requests needed for file clips."""

    GLOBALS = (b"wl_seat", b"ext_data_control_manager_v1")

    def __init__(self, client):
        self.client = client
        self.objects = {1: "display"}
        self.uri_sources = set()
        self.pending_devices = []
        self.offers = {}
        self.next_offer = 0xff000000
        self.fds = deque()

    def read_exact(self, size):
        result = bytearray()
        while len(result) < size:
            descriptors = array("i")
            part, messages, flags, _ = self.client.recvmsg(
                size - len(result), socket.CMSG_SPACE(8 * descriptors.itemsize), socket.MSG_CMSG_CLOEXEC
            )
            for level, kind, value in messages:
                if level == socket.SOL_SOCKET and kind == socket.SCM_RIGHTS:
                    descriptors.frombytes(value)
            self.fds.extend(descriptors)
            if len(self.fds) > 8 or flags & socket.MSG_CTRUNC:
                raise ValueError("Too many clipboard descriptors")
            if not part:
                raise EOFError
            result.extend(part)
        return bytes(result)

    def event(self, object_id, opcode, body, fd=None):
        packet = words(object_id, ((8 + len(body)) << 16) | opcode) + body
        if fd is None:
            self.client.sendall(packet)
        else:
            sent = self.client.sendmsg([packet], [(socket.SOL_SOCKET, socket.SCM_RIGHTS, words(fd))])
            self.client.sendall(packet[sent:])

    def add(self, object_id, kind):
        if not 1 < object_id < 0xff000000 or object_id in self.objects or len(self.objects) >= 64:
            raise ValueError("Invalid Wayland object")
        self.objects[object_id] = kind

    def remove(self, object_id):
        del self.objects[object_id]
        self.uri_sources.discard(object_id)
        self.event(1, 1, words(object_id))  # wl_display.delete_id

    def receive_selection(self, source):
        if self.objects.get(source) != "source":
            raise ValueError("Invalid selection source")
        if source in self.uri_sources:
            reader, writer = os.pipe()
            payload = bytearray()
            try:
                try:
                    self.event(source, 0, wire_string(URI_LIST), writer)
                finally:
                    os.close(writer)
                deadline = time.monotonic() + 2
                while len(payload) <= MAX_URI_BYTES:
                    remaining = deadline - time.monotonic()
                    if remaining <= 0 or not select.select([reader], [], [], remaining)[0]:
                        break
                    if not (part := os.read(reader, 65536)):
                        copy_items(local_paths(bytes(payload)))
                        break
                    payload.extend(part)
            finally:
                os.close(reader)
        self.event(source, 1, b"")  # ext_data_control_source_v1.cancelled

    def publish_selection(self):
        if not self.pending_devices:
            return
        payload = current_selection()
        for device in self.pending_devices:
            offer = 0
            if payload:
                offer = self.next_offer
                self.next_offer += 1
                self.objects[offer] = "offer"
                self.offers[offer] = payload
                self.event(device, 0, words(offer))
                self.event(offer, 0, wire_string(URI_LIST))
            self.event(device, 1, words(offer))
        self.pending_devices.clear()

    def send_selection(self, offer, mime):
        if not self.fds:
            raise ValueError("Missing clipboard descriptor")
        fd = self.fds.popleft()
        try:
            if mime != wire_string(URI_LIST):
                return
            os.set_blocking(fd, False)
            data = memoryview(self.offers[offer])
            deadline = time.monotonic() + 2
            while data:
                remaining = deadline - time.monotonic()
                if remaining <= 0 or not select.select([], [fd], [], remaining)[1]:
                    return
                try:
                    data = data[os.write(fd, data):]
                except BlockingIOError:
                    continue
        finally:
            os.close(fd)

    def handle(self, object_id, opcode, body):
        match self.objects.get(object_id), opcode:
            case "display", 0:  # wl_display.sync
                callback, = struct.unpack("=I", body)
                self.add(callback, "callback")
                self.publish_selection()
                self.event(callback, 0, words(0))
                self.remove(callback)
            case "display", 1:  # wl_display.get_registry
                registry, = struct.unpack("=I", body)
                self.add(registry, "registry")
                for name, interface in enumerate(self.GLOBALS, 1):
                    self.event(registry, 0, words(name) + wire_string(interface) + words(1))
            case "registry", 0:  # wl_registry.bind
                name, = struct.unpack_from("=I", body)
                if not 1 <= name <= len(self.GLOBALS):
                    raise ValueError("Unknown clipboard global")
                interface = self.GLOBALS[name - 1]
                version, new_id = struct.unpack("=II", body[4 + len(wire_string(interface)):])
                if version != 1 or body[4:-8] != wire_string(interface):
                    raise ValueError("Invalid clipboard global")
                self.add(new_id, ("seat", "manager")[name - 1])
                if name == 1:
                    self.event(new_id, 0, words(0))  # wl_seat.capabilities
            case "manager", 0:  # create_data_source
                source, = struct.unpack("=I", body)
                self.add(source, "source")
            case "manager", 1:  # get_data_device
                device, seat = struct.unpack("=II", body)
                if self.objects.get(seat) != "seat":
                    raise ValueError("Invalid clipboard seat")
                self.add(device, "device")
                self.pending_devices.append(device)
            case "source", 0:  # offer
                if body == wire_string(URI_LIST):
                    self.uri_sources.add(object_id)
            case "device", 0:  # set_selection
                source, = struct.unpack("=I", body)
                if object_id in self.pending_devices:
                    self.pending_devices.remove(object_id)
                if source:
                    self.receive_selection(source)
            case "offer", 0:  # receive
                self.send_selection(object_id, body)
            case "offer", 1 if not body:  # destroy a server-created object
                del self.objects[object_id]
                del self.offers[object_id]
            case ("manager", 2) | ("source", 1) | ("device", 1) if not body:
                if object_id in self.pending_devices:
                    self.pending_devices.remove(object_id)
                self.remove(object_id)
            case _:
                raise ValueError("Unsupported clipboard request")

    def run(self):
        try:
            while True:
                object_id, header = struct.unpack("=II", self.read_exact(8))
                size = header >> 16
                if size < 8 or size % 4:
                    raise ValueError("Invalid Wayland request size")
                self.handle(object_id, header & 0xffff, self.read_exact(size - 8))
        finally:
            while self.fds:
                os.close(self.fds.popleft())


def serve(directory, parent_pid):
    running = True

    def stop(_signal, _frame):
        nonlocal running
        running = False

    signal.signal(signal.SIGTERM, stop)
    endpoint = directory / "w"
    ready = directory / "ready"
    try:
        with socket.socket(socket.AF_UNIX) as server:
            server.bind(str(endpoint))
            server.listen(4)
            server.settimeout(0.2)
            ready.touch()
            while running and os.getppid() == parent_pid:
                try:
                    client, _ = server.accept()
                except TimeoutError:
                    continue
                with client:
                    client.settimeout(1)
                    try:
                        ClipboardClient(client).run()
                    except (EOFError, OSError, ValueError, struct.error):
                        pass
    finally:
        endpoint.unlink(missing_ok=True)
        ready.unlink(missing_ok=True)


if __name__ == "__main__":
    serve(Path(sys.argv[1]), int(sys.argv[2]))
