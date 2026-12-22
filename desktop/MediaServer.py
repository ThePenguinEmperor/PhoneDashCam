"""Serves clips, pictures and the live view to the app's own window. Only on this PC, and only with a random key in the path."""

import os
import re
import time
import secrets
import threading
import subprocess
from shutil import which
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import Log
import Paths

_RANGE = re.compile(r"bytes=(\d+)-(\d*)")
_NO_WINDOW = 0x08000000


# region helpers
def byte_range(header, size):
    """Returns (first, last) of a Range header, or None when the whole file is wanted or the header is unusable."""
    match = _RANGE.fullmatch(header or "")
    if match is None:
        return None
    first = int(match.group(1))
    last = min(int(match.group(2) or size - 1), size - 1)
    return (first, last) if first <= last else None
# endregion helpers


class _Handler(BaseHTTPRequestHandler):
    """GET /<key>/clip/<id>, /easy/<id>, /picture/<id>, /event/<time> and /live."""

    protocol_version = "HTTP/1.1"
    timeout = 60

    # region requests
    def do_GET(self):
        """Answers one request."""
        parts = self.path.split("?")[0].strip("/").split("/")
        if not secrets.compare_digest(parts[0], self.server.media.key):
            self.send_error(404)
            return
        try:
            if parts[1:] == ["live"]:
                self._send_live()
            else:
                self._send_file(self.server.media.path_for(*parts[1:3]))
        except (OSError, TypeError, ValueError):
            self.close_connection = True

    def log_message(self, format, *args):
        """Keeps the request log quiet."""
        return None
    # endregion requests

    # region sending
    def _send_file(self, path):
        if path is None or not os.path.isfile(path):
            self.send_error(404)
            return
        size = os.path.getsize(path)
        wanted = byte_range(self.headers.get("Range"), size)
        first, last = wanted or (0, size - 1)
        self.send_response(206 if wanted else 200)
        self.send_header("Content-Type", "video/mp4" if path.endswith(".mp4") else "image/jpeg")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(last - first + 1))
        if wanted:
            self.send_header("Content-Range", "bytes " + str(first) + "-" + str(last) + "/" + str(size))
        self.end_headers()
        with open(path, "rb") as file:
            file.seek(first)
            left = last - first + 1
            while left > 0:
                piece = file.read(min(left, 262144))
                if not piece:
                    break
                self.wfile.write(piece)
                left -= len(piece)

    def _send_live(self):
        """Sends live pictures as an endless multipart JPEG stream."""
        self.send_response(200)
        self.send_header("Content-Type", "multipart/x-mixed-replace; boundary=frame")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        number = 0
        while True:
            number, picture = self.server.media.next_picture(number)
            if not picture:
                continue
            head = "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: " + str(len(picture)) + "\r\n\r\n"
            self.wfile.write(head.encode("ascii") + picture + b"\r\n")
    # endregion sending


class MediaServer:
    """Knows where the files are and holds the newest live picture."""

    def __init__(self, library):
        self._library = library
        self._changed = threading.Condition()
        self._number = 0
        self._picture = b""
        self._converting = threading.Lock()
        self.key = secrets.token_urlsafe(16)
        self._server = ThreadingHTTPServer(("127.0.0.1", 0), _Handler)
        self._server.daemon_threads = True
        self._server.media = self

    # region control
    def start(self):
        """Starts serving in the background and returns the address, ending in a slash."""
        threading.Thread(target=self._server.serve_forever, daemon=True).start()
        return "http://127.0.0.1:" + str(self._server.server_port) + "/" + self.key + "/"

    def show(self, picture):
        """Replaces the live picture."""
        with self._changed:
            self._picture = picture
            self._number += 1
            self._changed.notify_all()

    def picture(self):
        """Returns (number, JPEG) of the newest live picture."""
        with self._changed:
            return self._number, self._picture

    def next_picture(self, seen):
        """Waits for a picture newer than the seen number; after a while the same one is returned again."""
        with self._changed:
            self._changed.wait_for(lambda: self._number > seen and self._picture, timeout=5)
            return self._number, self._picture
    # endregion control

    # region files
    def path_for(self, kind, number):
        """Returns the file behind an address, or None. 'easy' is a copy that every browser can play."""
        if kind == "picture":
            sighting = self._library.sighting(int(number))
            return sighting["picture"] if sighting else None
        if kind == "event":
            return Paths.in_app("data", "events", str(int(number)) + ".jpg")
        clip = self._library.clip(int(number))
        if clip is None or clip["path"] in ("", "-"):
            return None
        return self._easy_copy(clip["path"], int(number)) if kind == "easy" else clip["path"]

    def _easy_copy(self, path, number):
        """Converts a HEVC clip to H.264 with ffmpeg, once. The last 20 copies are kept."""
        target = Paths.in_app("data", "easy", str(number) + ".mp4")
        ffmpeg = which("ffmpeg")
        if ffmpeg is None:
            return path
        with self._converting:
            if not os.path.isfile(target):
                part = target + ".part.mp4"
                command = [ffmpeg, "-v", "error", "-y", "-i", path, "-c:v", "libx264", "-preset", "ultrafast", "-crf", "24",
                           "-pix_fmt", "yuv420p", "-c:a", "copy", "-movflags", "+faststart", part]
                done = subprocess.run(command, creationflags=_NO_WINDOW, capture_output=True, text=True)
                if done.returncode != 0:
                    Log.error("convert " + os.path.basename(path), done.stderr[-300:])
                    return path
                os.replace(part, target)
            os.utime(target, (time.time(), time.time()))
            self._drop_old(os.path.dirname(target))
        return target

    def _drop_old(self, folder):
        """Deletes all converted copies except the 20 used last."""
        copies = [os.path.join(folder, name) for name in os.listdir(folder)]
        for path in sorted(copies, key=os.path.getmtime, reverse=True)[20:]:
            os.remove(path)
    # endregion files
