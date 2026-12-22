"""Copies new clips from a phone, goes on where a copy stopped, and checks each one against the phone's evidence log."""

import os
import re
import time

import Log
import Evidence

PIECE = 512 * 1024
_CLIP_NAME = re.compile(r"(DashCam|Saved)_\d{8}_\d{6}\.mp4")


class BackupError(Exception):
    """A copy stopped; the next round goes on from there."""


class Backup:
    """Runs the copies for one connected phone. on_alert(text) tells the user about damaged evidence."""

    def __init__(self, session, library, settings, on_alert):
        self._session = session
        self._library = library
        self._settings = settings
        self._on_alert = on_alert
        self._sums = {}
        self.current = {}

    # region rounds
    def run_round(self, is_metered):
        """Gets the phone's list, then copies what is missing. Returns the number of copied clips."""
        answer = self._session.ask({"type": "clips"})
        if answer is None:
            return 0
        clips = [clip for clip in answer[0].get("clips", []) if _CLIP_NAME.fullmatch(clip["name"])]
        self._library.take_list(self._session.phone, clips)
        if is_metered or not self._settings["auto_backup"]:
            return 0
        self._get_evidence()
        copied = 0
        for clip in self._library.missing(self._session.phone):
            if not self._session.is_open or not self._settings["auto_backup"]:
                break
            copied += int(self._try_copy(clip))
        self.current = {}
        self._library.make_room(self._settings["keep_gb"] * 1000000000)
        return copied

    def _try_copy(self, clip):
        try:
            self._copy(clip)
            return True
        except (BackupError, OSError) as e:
            Log.error("copy " + clip["name"], e)
            return False
    # endregion rounds

    # region copying
    def _folder(self):
        """One folder per phone, named by the start of its random number."""
        safe = re.sub(r"[^0-9a-f]", "", self._session.phone.lower())[:8] or "phone"
        folder = os.path.join(self._settings.clips_folder(), safe)
        os.makedirs(folder, exist_ok=True)
        return folder

    def _copy(self, clip):
        path = os.path.join(self._folder(), clip["name"])
        part = path + ".part"
        have = os.path.getsize(part) if os.path.isfile(part) else 0
        size = clip["bytes"]
        started = time.time()
        with open(part, "ab") as file:
            while have < size:
                answer = self._session.ask({"type": "read", "name": clip["name"], "offset": have, "length": PIECE})
                if answer is None or not answer[1]:
                    raise BackupError("stopped at " + str(have) + " of " + str(size))
                file.write(answer[1])
                have += len(answer[1])
                self.current = {"name": clip["name"], "done": have, "size": size, "seconds": time.time() - started}
        self._check(clip, part, size)
        os.replace(part, path)
        os.utime(path, (clip["end"] / 1000, clip["end"] / 1000))
        self._library.set_copied(clip["id"], path, self._sums.get(clip["name"], ""))

    def _check(self, clip, part, size):
        """Compares size and checksum. A clip that is not in the log yet is fetched in a later round."""
        expected = self._sums.get(clip["name"])
        is_saved_part = clip["name"].startswith("Saved_")
        if expected is None and not is_saved_part:
            raise BackupError("not sealed by the phone yet")
        found = Evidence.file_sha256(part)
        if os.path.getsize(part) != size or (expected is not None and found != expected):
            os.remove(part)
            raise BackupError("the copy does not match the phone's checksum")
        self._sums[clip["name"]] = found
    # endregion copying

    # region evidence
    def _get_evidence(self):
        """Fetches the logs, checks their chain, and compares them with the copies kept here."""
        answer = self._session.ask({"type": "evidence"})
        logs = answer[0].get("logs", []) if answer else []
        for number, text in enumerate(logs):
            path = os.path.join(self._folder(), "evidence-" + str(number) + ".log")
            old = self._stored(path)
            if not Evidence.is_whole(text) or not Evidence.continues(old, text):
                self._on_alert("The phone's evidence log was changed. The earlier copy on this PC is kept.")
                path = path + "." + str(int(time.time()))
            with open(path, "w", encoding="ascii", newline="") as file:
                file.write(text)
            self._sums.update(Evidence.checksums(text))

    def _stored(self, path):
        """Returns the copy kept from the last round, empty for the first."""
        if not os.path.isfile(path):
            return ""
        with open(path, encoding="ascii", newline="") as file:
            return file.read()
    # endregion evidence
