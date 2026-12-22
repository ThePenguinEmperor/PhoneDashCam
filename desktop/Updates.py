"""Offers the newest phone app from the phone-app folder. Files are named DashCam-<build>.apk."""

import os
import re
import hashlib

import Log
import Paths

_NAME = re.compile(r"DashCam-(\d{1,9})\.apk")
MOST_PIECE = 1024 * 1024


class Updates:
    """Describes and reads the newest build; the checksum is worked out once per file."""

    def __init__(self, folder=None):
        self._folder = folder or os.path.join(Paths.app_folder(), "phone-app")
        self._known = {}

    # region builds
    def newest(self):
        """Returns (build, path) of the newest app, or None."""
        names = os.listdir(self._folder) if os.path.isdir(self._folder) else []
        matches = [match for match in map(_NAME.fullmatch, names) if match]
        found = [(int(match.group(1)), os.path.join(self._folder, match.group(0))) for match in matches]
        return max(found, default=None)

    def offer(self):
        """Returns what a phone needs to know about the newest build, or an empty dict."""
        newest = self.newest()
        if newest is None:
            return {}
        build, path = newest
        try:
            stamp = (path, os.path.getsize(path), os.path.getmtime(path))
            if stamp not in self._known:
                with open(path, "rb") as file:
                    self._known = {stamp: hashlib.file_digest(file, "sha256").hexdigest()}
            return {"build": build, "size": stamp[1], "sha256": self._known[stamp]}
        except OSError as e:
            Log.error("phone app", e)
            return {}

    def read(self, build, offset, length):
        """Returns one piece of a build, empty when that build is gone."""
        newest = self.newest()
        if newest is None or newest[0] != build or offset < 0:
            return b""
        with open(newest[1], "rb") as file:
            file.seek(offset)
            return file.read(min(max(length, 0), MOST_PIECE))
    # endregion builds
