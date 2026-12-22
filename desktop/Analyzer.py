"""
Looks through copied clips in the background: plates, people, vehicles and, if switched on, faces.
Clips with events come first; the others are done at night, so the PC stays quick during the day.
"""

import os
import time
import threading

import Log
import Faces
import Paths
import Plates
import Objects

try:
    import cv2
except ImportError:
    cv2 = None

LOOKS_PER_SECOND = 2
GAP_MS = 10000
NIGHT_HOURS = range(1, 7)


class Track:
    """The same thing over several pictures of one clip."""

    def __init__(self, kind, label):
        self.kind = kind
        self.labels = [label]
        self.first = 0
        self.last = 0
        self.score = 0.0
        self.crop = None
        self.print = None
        self.times = 0

    # region growing
    def add(self, time_ms, score, crop, label, print_bytes=None):
        """Adds one look, and keeps the clearest picture."""
        self.first = self.first or time_ms
        self.last = time_ms
        self.times += 1
        self.labels.append(label)
        if score > self.score:
            self.score, self.crop, self.print = score, crop, print_bytes
    # endregion growing


# region matching
def find_track(tracks, kind, time_ms, is_same):
    """Returns the running track that a new look belongs to, or None."""
    for track in reversed(tracks):
        if track.kind == kind and time_ms - track.last <= GAP_MS and is_same(track):
            return track
    return None


def match_plate(things, mark):
    """Returns the known plate that a reading belongs to, or None. Signs that cameras mix up count as equal."""
    for thing in things:
        if Plates.same_key(thing["mark"]) == Plates.same_key(mark):
            return thing
    return None


def match_face(things, print_bytes):
    """Returns the known face that is most like a new one, or None."""
    rated = [(Faces.likeness(thing["print"], print_bytes), thing) for thing in things if thing["print"]]
    best = max(rated, key=lambda pair: pair[0], default=(0, None))
    return best[1] if best[0] >= Faces.SAME_FACE else None
# endregion matching


class Analyzer:
    """Works through the library one clip at a time. on_seen(title) runs when something that has a name appears."""

    def __init__(self, library, settings, on_seen):
        self._library = library
        self._settings = settings
        self._on_seen = on_seen
        self._tools = {}
        self._wanted_all = threading.Event()
        self._wake = threading.Event()
        self.current = ""

    # region control
    @staticmethod
    def ready():
        """Returns which kinds can work with what is installed."""
        return {"plates": cv2 is not None and Plates.Plates.is_ready, "objects": Objects.is_ready(), "faces": Faces.is_ready()}

    def start(self):
        """Starts the background thread."""
        threading.Thread(target=self._run, daemon=True).start()

    def wake(self, is_all=False):
        """Looks for work now; with is_all also at clips without events, whatever the time."""
        if is_all:
            self._wanted_all.set()
        self._wake.set()

    def _run(self):
        while True:
            clip = self._library.unseen() if any(self._enabled().values()) else None
            is_night = time.localtime().tm_hour in NIGHT_HOURS
            if clip is None or not (clip["urgent"] or is_night or self._wanted_all.is_set()):
                self._wanted_all.clear()
                self._wake.wait(60)
                self._wake.clear()
                continue
            self.current = clip["name"]
            try:
                self.look(clip)
            except (OSError, ValueError, RuntimeError, cv2.error) as e:
                Log.error("look through " + clip["name"], e)
            self._library.set_looked(clip["id"])
            self.current = ""

    def _enabled(self):
        ready = self.ready()
        return {kind: ready[kind] and self._settings[kind] for kind in ready}
    # endregion control

    # region looking
    def look(self, clip):
        """Finds everything in one clip and stores it."""
        enabled = self._enabled()
        tracks = []
        for time_ms, picture in self._pictures(clip):
            if enabled["objects"]:
                self._look_for_objects(tracks, time_ms, picture)
            if enabled["plates"]:
                self._look_for_plates(tracks, time_ms, picture)
            if enabled["faces"]:
                self._look_for_faces(tracks, time_ms, picture)
        for track in tracks:
            self._store(clip, track)

    def _pictures(self, clip):
        """Yields (time, picture) a few times per second of film."""
        film = cv2.VideoCapture(clip["path"])
        try:
            step = max(1, round((film.get(cv2.CAP_PROP_FPS) or 30) / LOOKS_PER_SECOND))
            number = 0
            while film.grab():
                if number % step == 0:
                    is_fine, picture = film.retrieve()
                    if is_fine:
                        yield clip["start"] + int(film.get(cv2.CAP_PROP_POS_MSEC)), picture
                number += 1
        finally:
            film.release()

    def _tool(self, name, build):
        """Loads a recognizer the first time it is needed."""
        if name not in self._tools:
            self._tools[name] = build()
        return self._tools[name]

    def _look_for_objects(self, tracks, time_ms, picture):
        for label, score, box in self._tool("objects", Objects.Objects).find(picture):
            track = find_track(tracks, "object", time_ms, lambda old, name=label: old.labels[0] == name)
            self._add(tracks, track, "object", label, time_ms, score, self._crop(picture, box))

    def _look_for_plates(self, tracks, time_ms, picture):
        for mark, score, box in self._tool("plates", Plates.Plates).find(picture):
            track = find_track(tracks, "plate", time_ms, lambda old, new=mark: Plates.is_near(Plates.best_of(old.labels), new))
            self._add(tracks, track, "plate", mark, time_ms, score, self._crop(picture, box))

    def _look_for_faces(self, tracks, time_ms, picture):
        for print_bytes, score, box in self._tool("faces", Faces.Faces).find(picture):
            track = find_track(tracks, "face", time_ms, lambda old, new=print_bytes: Faces.likeness(old.print, new) >= Faces.SAME_FACE)
            self._add(tracks, track, "face", "face", time_ms, score, self._crop(picture, box), print_bytes)

    @staticmethod
    def _add(tracks, track, kind, label, time_ms, score, crop, print_bytes=None):
        if track is None:
            track = Track(kind, label)
            track.labels.clear()
            tracks.append(track)
        track.add(time_ms, score, crop, label, print_bytes)

    @staticmethod
    def _crop(picture, box):
        """Cuts out a box with a margin of a third on each side."""
        left, top, right, bottom = box
        x, y = (right - left) // 3, (bottom - top) // 3
        return picture[max(0, top - y):bottom + y, max(0, left - x):right + x].copy()
    # endregion looking

    # region storing
    def _store(self, clip, track):
        """Saves a track. A plate needs two readings, which drops most misreadings."""
        if track.kind == "plate" and track.times < Plates.FEWEST_READINGS:
            return
        label = Plates.best_of(track.labels)
        thing = self._thing_for(track, label)
        number = self._library.add_sighting({
            "clip": clip["id"], "thing": thing["id"] if thing else None, "kind": track.kind, "label": label,
            "first": track.first, "last": track.last, "score": track.score, "picture": self._save(clip, track)})
        if thing and thing["name"]:
            self._on_seen(thing["name"], number)

    def _thing_for(self, track, label):
        """Finds or adds the plate or face; objects such as 'car' have no identity of their own."""
        if track.kind == "object":
            return None
        things = self._library.things(track.kind)
        if track.kind == "plate":
            known = match_plate(things, label)
            return known or {"id": self._library.add_thing("plate", label, None), "name": ""}
        known = match_face(things, track.print)
        if known is None:
            return {"id": self._library.add_thing("face", "", track.print), "name": ""}
        self._library.set_print(known["id"], "", Faces.blend(known["print"], track.print))
        return known

    @staticmethod
    def _save(clip, track):
        """Writes the clearest cut-out and returns its path."""
        name = str(clip["id"]) + "-" + str(track.first) + "-" + str(id(track)) + ".jpg"
        path = Paths.in_app("data", "seen", name)
        if track.crop is None or not track.crop.size:
            return ""
        is_fine, data = cv2.imencode(".jpg", track.crop)
        if not is_fine:
            return ""
        with open(path, "wb") as file:
            file.write(data.tobytes())
        return os.path.abspath(path)
    # endregion storing
