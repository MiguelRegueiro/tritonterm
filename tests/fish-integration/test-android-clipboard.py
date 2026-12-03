#!/usr/bin/env python3
"""Verify the guest clipboard's Wayland file transfer and Android staging."""
from array import array
import os
from pathlib import Path
import runpy
import socket
import struct
import tempfile
import threading
import time
import unittest


SCRIPT = Path(__file__).resolve().parents[2] / "app/src/main/assets/tritonterm-clipboard.py"


class AndroidClipboardTest(unittest.TestCase):
    def test_wayland_selection_stages_the_selected_folder(self):
        bridge = runpy.run_path(str(SCRIPT))
        with tempfile.TemporaryDirectory() as work:
            folder = Path(work) / "A folder #雪"
            folder.mkdir()
            (folder / "nested.txt").write_text("contents")
            root = Path(work) / "clipboard"
            root.mkdir()
            bridge["copy_items"].__globals__["ROOT"] = root
            sender, receiver = socket.socketpair()
            with sender, receiver:
                sender.settimeout(3)
                client = bridge["ClipboardClient"](receiver)
                client.add(4, "source")
                client.add(5, "device")
                client.handle(4, 0, bridge["wire_string"](b"text/uri-list"))
                worker = threading.Thread(target=client.handle, args=(5, 0, struct.pack("=I", 4)))
                worker.start()
                try:
                    data, messages, _, _ = sender.recvmsg(256, socket.CMSG_SPACE(4))
                    self.assertEqual(struct.unpack_from("=I", data)[0], 4)
                    descriptors = array("i")
                    for level, kind, value in messages:
                        if level == socket.SOL_SOCKET and kind == socket.SCM_RIGHTS:
                            descriptors.frombytes(value)
                    self.assertEqual(len(descriptors), 1)
                    with os.fdopen(descriptors[0], "wb") as stream:
                        stream.write((folder.as_uri() + "\r\n").encode())
                    deadline = time.monotonic() + 3
                    while not (batches := list(root.glob("*.ready"))) and time.monotonic() < deadline:
                        time.sleep(0.01)
                    self.assertEqual(len(batches), 1)
                    batch = batches[0]
                    self.assertEqual((batch / "0" / folder.name / "nested.txt").read_text(), "contents")
                    (root / f"{batch.stem}.reply").write_bytes(b"ok")
                finally:
                    worker.join(timeout=7)
                self.assertFalse(worker.is_alive())
                self.assertEqual(sender.recv(8), struct.pack("=II", 4, (8 << 16) | 1))

    def test_remote_and_non_file_uris_are_rejected(self):
        local_paths = runpy.run_path(str(SCRIPT))["local_paths"]
        for uri in (b"file://remote/home/triton/a", b"https://remote/a", b"file:///tmp/%00"):
            with self.subTest(uri=uri), self.assertRaises(ValueError):
                local_paths(uri)

    def test_paste_uses_the_current_android_file_selection(self):
        bridge = runpy.run_path(str(SCRIPT))
        current_selection = bridge["current_selection"]
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            current_selection.__globals__["ROOT"] = root
            batch = root / ("a" * 32 + ".ready")
            item = batch / "0" / "notes #1.txt"
            item.parent.mkdir(parents=True)
            item.touch()

            def answer_queries():
                for value in (batch.name, ""):
                    deadline = time.monotonic() + 1
                    while not (requests := list(root.glob("*.query"))) and time.monotonic() < deadline:
                        time.sleep(0.005)
                    if not requests:
                        return
                    request = requests[0]
                    request.unlink()
                    temporary = request.with_suffix(".tmp")
                    temporary.write_text(value)
                    temporary.rename(request.with_suffix(".reply"))

            receiver = threading.Thread(target=answer_queries)
            receiver.start()
            try:
                self.assertEqual(bridge["local_paths"](current_selection()), [str(item)])
                self.assertEqual(current_selection(), b"")
            finally:
                receiver.join()


if __name__ == "__main__":
    unittest.main()
