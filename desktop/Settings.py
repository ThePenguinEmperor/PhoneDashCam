"""The user's choices and the pairing secret, kept in data/settings.json."""

import os
import json
import secrets
import threading

import Log
import Paths

DEFAULTS = {"secret": "", "keep_gb": 40, "faces": False, "plates": True, "objects": True, "auto_backup": True,
            "clips_folder": ""}


class Settings:
    """Behaves like a small dict that saves every change."""

    def __init__(self, path=None):
        self._path = path or Paths.in_app("data", "settings.json")
        self._lock = threading.Lock()
        self._values = dict(DEFAULTS)
        self._load()

    # region values
    def __getitem__(self, name):
        return self._values[name]

    def update(self, changes):
        """Takes over known names whose value has the right type, and saves."""
        with self._lock:
            for name, value in changes.items():
                if name in DEFAULTS and isinstance(value, type(DEFAULTS[name])):
                    self._values[name] = value
            self._save()

    def secret(self):
        """The 16 byte pairing secret, made once."""
        if len(self._values["secret"]) != 32:
            self.update({"secret": secrets.token_hex(16)})
        return bytes.fromhex(self._values["secret"])

    def clips_folder(self):
        """Where copied clips are kept."""
        folder = self._values["clips_folder"] or Paths.in_app("data", "clips")
        os.makedirs(folder, exist_ok=True)
        return folder
    # endregion values

    # region file
    def _load(self):
        if not os.path.isfile(self._path):
            return
        try:
            with open(self._path, encoding="ascii") as file:
                stored = json.load(file)
            self._values.update({name: stored[name] for name in DEFAULTS if name in stored})
        except (OSError, ValueError) as e:
            Log.error("settings", e)

    def _save(self):
        part = self._path + ".part"
        try:
            with open(part, "w", encoding="ascii") as file:
                json.dump(self._values, file, indent=4)
            os.replace(part, self._path)
        except OSError as e:
            Log.error("settings", e)
    # endregion file
