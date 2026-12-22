"""The database of copied clips, their events, and everything that was recognized in them."""

import os
import sqlite3
import threading

import Paths

SCHEMA = """
CREATE TABLE IF NOT EXISTS clips(
    id INTEGER PRIMARY KEY, phone TEXT, name TEXT, start INTEGER, end INTEGER, bytes INTEGER, saved INTEGER DEFAULT 0,
    sha256 TEXT DEFAULT '', path TEXT DEFAULT '', on_phone INTEGER DEFAULT 1, looked INTEGER DEFAULT 0, UNIQUE(phone, name));
CREATE TABLE IF NOT EXISTS events(
    id INTEGER PRIMARY KEY, phone TEXT, time INTEGER, reason TEXT, pinned INTEGER, UNIQUE(phone, time, reason));
CREATE TABLE IF NOT EXISTS things(
    id INTEGER PRIMARY KEY, kind TEXT, mark TEXT DEFAULT '', print BLOB, name TEXT DEFAULT '');
CREATE TABLE IF NOT EXISTS sightings(
    id INTEGER PRIMARY KEY, clip INTEGER, thing INTEGER, kind TEXT, label TEXT, first INTEGER, last INTEGER,
    score REAL, picture TEXT DEFAULT '');
CREATE INDEX IF NOT EXISTS sightings_by_thing ON sightings(thing);
CREATE INDEX IF NOT EXISTS sightings_by_clip ON sightings(clip);
"""


class Library:
    """All calls are safe from any thread. Rows leave as plain dicts. Times are milliseconds since 1970."""

    def __init__(self, path=None):
        self._lock = threading.RLock()
        self._base = sqlite3.connect(path or Paths.in_app("data", "library.db"), check_same_thread=False)
        self._base.row_factory = sqlite3.Row
        with self._lock, self._base:
            self._base.executescript(SCHEMA)

    # region access
    def _read(self, query, values=()):
        with self._lock:
            return [dict(row) for row in self._base.execute(query, values)]

    def _write(self, query, values=()):
        with self._lock, self._base:
            return self._base.execute(query, values).lastrowid
    # endregion access

    # region clips
    def take_list(self, phone, clips):
        """Takes over the phone's clip list with its events."""
        with self._lock, self._base:
            self._base.execute("UPDATE clips SET on_phone=0 WHERE phone=?", (phone,))
            for clip in clips:
                row = (phone, clip["name"], clip["start"], clip["end"], clip["bytes"], int(clip["saved"]))
                self._base.execute("INSERT INTO clips(phone,name,start,end,bytes,saved) VALUES(?,?,?,?,?,?) ON CONFLICT(phone,name) "
                                   "DO UPDATE SET on_phone=1, end=excluded.end, bytes=excluded.bytes", row)
                for event in clip["events"]:
                    self.add_event(phone, event["time"], event["reason"], event["pinned"])
            self._base.execute("DELETE FROM clips WHERE on_phone=0 AND path='' AND phone=?", (phone,))

    def missing(self, phone):
        """Returns the phone's clips that are not copied yet: those with events first, then the oldest."""
        return self._read("SELECT c.*, EXISTS(SELECT 1 FROM events e WHERE e.phone=c.phone AND e.pinned=1 AND e.time BETWEEN "
                          "c.start-30000 AND c.end+30000) AS urgent FROM clips c WHERE phone=? AND path='' AND on_phone=1 "
                          "ORDER BY urgent DESC, saved DESC, start", (phone,))

    def set_copied(self, clip_id, path, sha256):
        """Notes that a clip was copied and checked."""
        self._write("UPDATE clips SET path=?, sha256=? WHERE id=?", (path, sha256, clip_id))

    def clip(self, clip_id):
        """Returns one clip, or None."""
        rows = self._read("SELECT * FROM clips WHERE id=?", (clip_id,))
        return rows[0] if rows else None

    def clips(self, start, end):
        """Returns the clips that touch a time span, oldest first."""
        return self._read("SELECT * FROM clips WHERE end>=? AND start<? AND saved=0 ORDER BY start", (start, end))

    def days(self):
        """Returns the local days that have clips, newest first, as text."""
        rows = self._read("SELECT DISTINCT date(start/1000,'unixepoch','localtime') AS day FROM clips ORDER BY day DESC")
        return [row["day"] for row in rows]

    def totals(self):
        """Returns how many clips are copied, their size, and how many still wait on a phone."""
        return self._read("SELECT COALESCE(SUM(LENGTH(path)>1),0) AS copied, COALESCE(SUM(CASE WHEN LENGTH(path)>1 THEN bytes END),0) AS bytes, "
                          "COALESCE(SUM(path=''),0) AS waiting, COALESCE(SUM(LENGTH(path)>1 AND looked=0),0) AS unseen FROM clips")[0]

    def make_room(self, most_bytes):
        """Deletes the oldest copies without events until the rest fits. Clips near pinned events and saved parts stay."""
        spare = self.totals()["bytes"] - most_bytes
        rows = self._read("SELECT id, path, bytes FROM clips c WHERE LENGTH(path)>1 AND saved=0 AND NOT EXISTS(SELECT 1 FROM events e WHERE "
                          "e.phone=c.phone AND e.pinned=1 AND e.time BETWEEN c.start-30000 AND c.end+30000) ORDER BY start")
        for row in rows:
            if spare <= 0:
                break
            if os.path.isfile(row["path"]):
                os.remove(row["path"])
            self._write("DELETE FROM sightings WHERE clip=?", (row["id"],))
            self._write("UPDATE clips SET path='-' WHERE id=?", (row["id"],))
            self._write("DELETE FROM clips WHERE id=? AND on_phone=0", (row["id"],))
            spare -= row["bytes"]
    # endregion clips

    # region events
    def add_event(self, phone, time, reason, pinned):
        """Adds an event once."""
        with self._lock, self._base:
            self._base.execute("INSERT OR IGNORE INTO events(phone,time,reason,pinned) VALUES(?,?,?,?)", (phone, time, reason, int(pinned)))

    def events(self, limit):
        """Returns the newest events with the clip that holds each, if there is one."""
        return self._read("SELECT e.*, (SELECT c.id FROM clips c WHERE c.phone=e.phone AND c.saved=0 AND e.time BETWEEN c.start-1000 "
                          "AND c.end+1000 LIMIT 1) AS clip FROM events e ORDER BY e.time DESC LIMIT ?", (limit,))
    # endregion events

    # region recognition
    def unseen(self):
        """Returns the next copied clip to look through, clips with events first; None when all are done."""
        rows = self._read("SELECT c.*, EXISTS(SELECT 1 FROM events e WHERE e.phone=c.phone AND e.time BETWEEN c.start-30000 AND "
                          "c.end+30000) AS urgent FROM clips c WHERE path NOT IN ('','-') AND looked=0 ORDER BY urgent DESC, start LIMIT 1")
        return rows[0] if rows else None

    def set_looked(self, clip_id):
        """Notes that a clip was looked through."""
        self._write("UPDATE clips SET looked=1 WHERE id=?", (clip_id,))

    def things(self, kind):
        """Returns all known things of a kind: 'plate' or 'face'."""
        return self._read("SELECT * FROM things WHERE kind=?", (kind,))

    def add_thing(self, kind, mark, print_bytes):
        """Adds a new thing and returns its number."""
        return self._write("INSERT INTO things(kind,mark,print) VALUES(?,?,?)", (kind, mark, print_bytes))

    def set_print(self, thing_id, mark, print_bytes):
        """Updates how a thing is recognized."""
        self._write("UPDATE things SET mark=?, print=? WHERE id=?", (mark, print_bytes, thing_id))

    def set_name(self, thing_id, name):
        """Names a thing; every sighting of it, past and future, shows the name."""
        self._write("UPDATE things SET name=? WHERE id=?", (name.strip()[:60], thing_id))

    def merge(self, thing_id, into_id):
        """Makes two things one, for when the same one was taken for two."""
        if thing_id == into_id:
            return
        self._write("UPDATE sightings SET thing=? WHERE thing=?", (into_id, thing_id))
        self._write("DELETE FROM things WHERE id=?", (thing_id,))

    def forget(self, thing_id):
        """Deletes a thing with all its sightings and pictures."""
        for row in self._read("SELECT picture FROM sightings WHERE thing=? AND picture!=''", (thing_id,)):
            if os.path.isfile(row["picture"]):
                os.remove(row["picture"])
        self._write("DELETE FROM sightings WHERE thing=?", (thing_id,))
        self._write("DELETE FROM things WHERE id=?", (thing_id,))

    def add_sighting(self, sighting):
        """Adds a sighting given as a dict with the table's column names; returns its number."""
        names = ("clip", "thing", "kind", "label", "first", "last", "score", "picture")
        values = tuple(sighting.get(name) for name in names)
        return self._write("INSERT INTO sightings(clip,thing,kind,label,first,last,score,picture) VALUES(?,?,?,?,?,?,?,?)", values)

    def sighting(self, sighting_id):
        """Returns one sighting, or None."""
        rows = self._read("SELECT * FROM sightings WHERE id=?", (sighting_id,))
        return rows[0] if rows else None

    def seen(self, text, kind):
        """
        Returns what was seen, newest first, one row per plate or face and one per object sighting.

        Args:
            text: Part of a name, plate or label; empty finds everything.
            kind: 'plate', 'face', 'object' or empty for all.
        """
        like = "%" + text.strip().upper() + "%"
        return self._read(
            "SELECT s.kind, s.thing, s.clip, s.id AS sighting, COALESCE(NULLIF(t.name,''), NULLIF(t.mark,''), s.label) AS title, "
            "COALESCE(t.name,'') AS name, s.label, MAX(s.last) AS last, MIN(s.first) AS first, COUNT(*) AS times FROM sightings s "
            "LEFT JOIN things t ON t.id=s.thing WHERE (UPPER(s.label) LIKE ? OR UPPER(COALESCE(t.name,'')) LIKE ? OR "
            "COALESCE(t.mark,'') LIKE ?) AND (?='' OR s.kind=?) GROUP BY COALESCE('t'||s.thing, 's'||s.id) ORDER BY last DESC LIMIT 200",
            (like, like, like, kind, kind))

    def sightings_of(self, thing_id):
        """Returns every sighting of one thing, newest first."""
        return self._read("SELECT * FROM sightings WHERE thing=? ORDER BY first DESC LIMIT 200", (thing_id,))

    def sightings_in(self, clip_id):
        """Returns what was seen in one clip, in order."""
        return self._read("SELECT s.*, COALESCE(NULLIF(t.name,''), NULLIF(t.mark,''), s.label) AS title FROM sightings s "
                          "LEFT JOIN things t ON t.id=s.thing WHERE clip=? ORDER BY first", (clip_id,))
    # endregion recognition
