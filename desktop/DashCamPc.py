"""
DashCam for the PC: backs up the phone's clips, shows its live view, and finds plates, people and vehicles in the clips.

Run: .venv\\Scripts\\pythonw DashCamPc.py    (add --tray to start hidden)
"""

import os
import sys
import shutil
import datetime

import webview

import Paths
import QrCode
import Autostart
from Tray import Tray
from Phones import Phones
from Library import Library
from Updates import Updates
from Settings import Settings
from Analyzer import Analyzer
from MediaServer import MediaServer
from PhoneServer import PORT, PhoneServer


class Api:
    """What the window's page can call. Only plain values cross over."""

    def __init__(self):
        self._settings = Settings()
        self._library = Library()
        self._media = MediaServer(self._library)
        self._analyzer = Analyzer(self._library, self._settings, self._on_seen)
        parts = (self._library, self._settings, self._media, Updates(), self._analyzer)
        self._phones = Phones(parts, self._alert)
        self._server = PhoneServer(self._settings.secret, self._phones)
        self._address = self._media.start()
        self._tray = None
        self._window = None

    # region start
    def _begin(self, window):
        """Connects the window and starts the background work."""
        self._window = window
        self._tray = Tray("DashCam", Paths.resource("DashCam.ico"), self._menu, self._on_command)
        self._server.start()
        self._analyzer.start()

    @staticmethod
    def _menu():
        return [("show", "Open DashCam"), ("quit", "Quit")]

    def _on_command(self, command):
        if command == "show":
            self._window.show()
            self._window.restore()
        elif command == "quit":
            self._phones.set_live(False)
            self._tray.close()
            os._exit(0)

    def _on_closing(self):
        """The close button only hides the window, so backups go on."""
        self._phones.set_live(False)
        self._window.hide()
        return False

    def _alert(self, title, text):
        if self._tray is not None:
            self._tray.notify(title, text)

    def _on_seen(self, name, sighting):
        self._alert(name + " was seen", "Open Seen to look at the picture.")
    # endregion start

    # region phone
    def state(self):
        """Returns everything that the top of the window shows."""
        session = self._phones.session
        backup = self._phones.backup
        return {"connected": session is not None, "name": session.name if session else "", "status": self._phones.status,
                "copy": backup.current if backup else {}, "totals": self._library.totals(), "problem": self._server.problem,
                "looking": self._analyzer.current, "media": self._address}

    def pair_code(self):
        """Returns the pairing code as a picture and as text."""
        hosts = ",".join(self._phones.hosts())
        text = "|".join(("DASHCAM1", str(PORT), hosts, self._settings.secret().hex()))
        return {"text": text, "svg": QrCode.svg(text)} if hosts else {"text": "", "svg": ""}

    def new_pair_code(self):
        """Makes a new secret, so phones that know only the old one cannot connect any more."""
        self._settings.update({"secret": ""})
        return self.pair_code()

    def set_live(self, on):
        """Starts or stops the live view."""
        return self._phones.set_live(bool(on))

    def order(self, kind, on):
        """Switches the lamp or recording, or marks an event."""
        return kind in ("torch", "record", "pin") and self._phones.tell({"type": kind, "on": bool(on)})

    def set_phone(self, changes):
        """Changes security settings on the phone, which checks every value itself."""
        return self._phones.tell({**changes, "type": "settings"})

    def back_up_now(self):
        """Starts a backup round."""
        self._phones.back_up_now()
    # endregion phone

    # region library
    def days(self):
        """Returns the days that have clips."""
        return self._library.days()

    def day(self, text):
        """Returns the clips and events of one local day, given as 2026-12-31."""
        first = datetime.datetime.strptime(text, "%Y-%m-%d")
        start = int(first.timestamp() * 1000)
        end = int((first + datetime.timedelta(days=1)).timestamp() * 1000)
        clips = [self._clip(clip) for clip in self._library.clips(start, end)]
        events = [event for event in self._library.events(5000) if start <= event["time"] < end]
        return {"start": start, "end": end, "clips": clips, "events": events}

    def events(self):
        """Returns the newest events."""
        rows = self._library.events(300)
        for row in rows:
            row["picture"] = os.path.isfile(Paths.in_app("data", "events", str(row["time"]) + ".jpg"))
        return rows

    def clip(self, clip_id):
        """Returns one clip with what was seen in it."""
        clip = self._library.clip(clip_id)
        return {**self._clip(clip), "seen": self._library.sightings_in(clip_id)} if clip else None

    @staticmethod
    def _clip(clip):
        return {"id": clip["id"], "name": clip["name"], "start": clip["start"], "end": clip["end"],
                "copied": len(clip["path"]) > 1, "sha256": clip["sha256"]}

    def export(self, clip_id):
        """Copies the untouched clip to a place the user chooses, with its checksum in a text file beside it."""
        clip = self._library.clip(clip_id)
        if clip is None or len(clip["path"]) < 2:
            return False
        chosen = self._window.create_file_dialog(webview.FileDialog.SAVE, save_filename=clip["name"])
        if not chosen:
            return False
        target = chosen if isinstance(chosen, str) else chosen[0]
        shutil.copy2(clip["path"], target)
        with open(target + ".sha256.txt", "w", encoding="ascii") as file:
            file.write(clip["sha256"] + "  " + clip["name"] + "\n")
        return True

    def open_folder(self):
        """Opens the folder with the copied clips."""
        os.startfile(self._settings.clips_folder())
    # endregion library

    # region recognition
    def seen(self, text, kind):
        """Returns what was recognized, filtered by text and kind."""
        return self._library.seen(str(text), str(kind))

    def sightings(self, thing_id):
        """Returns all sightings of one plate or face."""
        return self._library.sightings_of(thing_id)

    def name_thing(self, thing_id, name):
        """Names a plate or face. When the name exists already for the same kind, both become one."""
        kinds = [(kind, self._library.things(kind)) for kind in ("plate", "face")]
        kind, things = next((pair for pair in kinds if any(thing["id"] == thing_id for thing in pair[1])), ("", []))
        same = [thing for thing in things if thing["name"] and thing["name"].lower() == name.strip().lower() and thing["id"] != thing_id]
        if kind == "face" and same:
            self._library.merge(thing_id, same[0]["id"])
        else:
            self._library.set_name(thing_id, name)

    def forget_thing(self, thing_id):
        """Deletes a plate or face with all its pictures."""
        self._library.forget(thing_id)

    def look_now(self):
        """Looks through all copied clips now instead of at night."""
        self._analyzer.wake(True)
    # endregion recognition

    # region settings
    def settings(self):
        """Returns the user's choices, without the secret."""
        names = ("keep_gb", "faces", "plates", "objects", "auto_backup")
        chosen = {name: self._settings[name] for name in names}
        return {**chosen, "ready": self._analyzer.ready(), "autostart": Autostart.is_on(), "is_built": getattr(sys, "frozen", False)}

    def set_settings(self, changes):
        """Changes the user's choices."""
        allowed = ("keep_gb", "faces", "plates", "objects", "auto_backup")
        if "autostart" in changes:
            Autostart.set_on(bool(changes["autostart"]))
        self._settings.update({name: value for name, value in changes.items() if name in allowed})
        self._analyzer.wake()
        return self.settings()
    # endregion settings


# region main
def main():
    """Opens the window, or shows the one that is already running."""
    if Tray.show_running():
        return
    api = Api()
    is_hidden = Autostart.TRAY in sys.argv
    window = webview.create_window("DashCam", Paths.resource("web", "index.html"), js_api=api, width=1180, height=800,
                                   min_size=(820, 600), background_color="#101418", hidden=is_hidden)
    window.events.closing += api._on_closing
    webview.start(api._begin, window)


if __name__ == "__main__":
    main()
# endregion main
