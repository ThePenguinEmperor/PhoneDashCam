"""Everything around the connected phone: status, backup rounds, events and alerts."""

import time
import threading

import Log
import Paths
import NetInfo
from Backup import Backup

ROUND_S = 60
STATUS_S = 15
LIVE_STATUS_S = 2
AWAY_S = 120


class Phones:
    """The listener of PhoneServer. alert(title, text) shows a notification; analyzer looks through new clips."""

    def __init__(self, parts, alert):
        self._library, self._settings, self._media, self._updates, self._analyzer = parts
        self._alert = alert
        self._secrets_file = Paths.in_app("secrets.properties")
        self._round = threading.Event()
        self.session = None
        self.status = {}
        self.backup = None
        self.live_wanted = False

    # region listener
    def hosts(self):
        """The addresses a phone should try."""
        return NetInfo.best_hosts(NetInfo.ipv4_addresses() + NetInfo.extra_hosts(self._secrets_file))

    def welcome(self, session):
        """The first answer to a phone: where to find this PC, and the newest app."""
        return {"type": "welcome", "hosts": self.hosts(), "update": self._updates.offer()}

    def on_phone(self, session, is_connected):
        """Starts the work for a new phone, or tidies up after one that left."""
        if is_connected:
            self.session = session
            for work in (self._watch_status, self._run_backups):
                threading.Thread(target=self._guard, args=(work, session), daemon=True).start()
        elif self.session is session:
            was_watching = self.status.get("guard") and self.status.get("recording")
            self.session, self.status, self.backup = None, {}, None
            if was_watching:
                threading.Timer(AWAY_S, self._warn_away, (session.name,)).start()

    def on_message(self, session, head, body):
        """Handles what the phone sends by itself."""
        kind = head.get("type")
        if kind == "frame":
            self._media.show(body)
        elif kind == "event":
            self._on_event(session, head, body)
        elif kind == "apk":
            return {}, self._updates.read(int(head["build"]), int(head["offset"]), int(head["length"]))
        return None

    def _on_event(self, session, head, body):
        moment = int(head["time"])
        reason = str(head["reason"])[:60]
        self._library.add_event(session.phone, moment, reason, bool(head.get("pinned")))
        if body:
            with open(Paths.in_app("data", "events", str(moment) + ".jpg"), "wb") as file:
                file.write(body)
        self._alert(reason, session.name + ", " + time.strftime("%H:%M:%S", time.localtime(moment / 1000)))

    def _warn_away(self, name):
        if self.session is None:
            self._alert("Security camera is offline", name + " has not answered for two minutes.")
    # endregion listener

    # region orders
    def tell(self, head):
        """Sends an order to the phone; False when none is connected."""
        session = self.session
        return session is not None and session.send(head)

    def set_live(self, on):
        """Starts or stops the live view."""
        self.live_wanted = on
        return self.tell({"type": "live", "on": on})

    def back_up_now(self):
        """Starts a backup round without waiting for the next minute."""
        self._round.set()
    # endregion orders

    # region background
    def _guard(self, work, session):
        try:
            work(session)
        except (OSError, KeyError, ValueError, TypeError) as e:
            Log.error("work for " + session.name, e)

    def _watch_status(self, session):
        """Asks for the status now and then; this also tells the phone that the PC is still there."""
        if self.live_wanted:
            self.set_live(True)
        while session.is_open:
            answer = session.ask({"type": "status"})
            if answer is not None and self.session is session:
                self.status = answer[0]
            time.sleep(LIVE_STATUS_S if self.live_wanted else STATUS_S)

    def _run_backups(self, session):
        backup = Backup(session, self._library, self._settings, lambda text: self._alert("Check your evidence", text))
        self.backup = backup
        while session.is_open:
            answer = session.ask({"type": "status"})
            if answer is not None and backup.run_round(bool(answer[0].get("metered"))):
                self._analyzer.wake()
            session.send(self.welcome(session))
            self._round.wait(ROUND_S)
            self._round.clear()
    # endregion background
