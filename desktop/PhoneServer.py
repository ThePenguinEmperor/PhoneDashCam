"""
Waits for paired phones on the home network and over Tailscale. Phones always call the PC.
Only private and Tailscale addresses are accepted, and only with the pairing secret.
"""

import hmac
import queue
import socket
import hashlib
import itertools
import threading

import Log
import NetInfo
from SecureChannel import SecureChannel

HOST = ""
PORT = 8771
QUESTION = b"DCQ1"
ANSWER = b"DCA1"
PROOF_BYTES = 16
ANSWER_S = 30
SILENCE_S = 90


# region discovery
def proof(secret, word, start):
    """Shows that the sender knows the secret, without telling it."""
    return hmac.new(secret, word + start, hashlib.sha256).digest()[:PROOF_BYTES]


def answer_to(secret, data):
    """Returns the answer to a phone's broadcast, or None when it is not from a paired phone."""
    if len(data) != len(QUESTION) + 2 * PROOF_BYTES or not data.startswith(QUESTION):
        return None
    start = data[len(QUESTION):len(QUESTION) + PROOF_BYTES]
    if not hmac.compare_digest(data[-PROOF_BYTES:], proof(secret, b"find", start)):
        return None
    return ANSWER + proof(secret, b"here", start)
# endregion discovery


class PhoneSession:
    """One connected phone."""

    def __init__(self, channel, hello):
        self._channel = channel
        self._ids = itertools.count(1)
        self._waiting = {}
        self.phone = str(hello.get("phone", ""))[:64]
        self.name = str(hello.get("name", "Phone"))[:64]
        self.build = int(hello.get("build", 0))
        self.is_open = True

    # region messages
    def send(self, head, body=b""):
        """Sends a message; False when the phone is gone."""
        try:
            self._channel.send(head, body)
            return True
        except OSError as e:
            Log.error("send to phone", e)
            self.is_open = False
            return False

    def ask(self, head):
        """Asks the phone something and returns (head, body), or None when no answer comes."""
        number = next(self._ids)
        slot = queue.Queue(1)
        self._waiting[number] = slot
        try:
            if not self.send({**head, "id": number}):
                return None
            return slot.get(timeout=ANSWER_S)
        except queue.Empty:
            return None
        finally:
            self._waiting.pop(number, None)

    def take_answer(self, head, body):
        """Hands an answer to whoever waits for it."""
        slot = self._waiting.get(head.get("re"))
        if slot is not None and slot.empty():
            slot.put((head, body))
    # endregion messages


class PhoneServer:
    """
    Accepts phones and passes their messages on.
    The listener has welcome(session), returning the first answer; on_phone(session, is_connected);
    and on_message(session, head, body), returning an answer (head, body) or None.
    """

    def __init__(self, get_secret, listener):
        self._get_secret = get_secret
        self._listener = listener
        self.problem = ""

    # region control
    def start(self):
        """Starts listening in the background."""
        for work in (self._accept, self._answer_broadcasts):
            threading.Thread(target=self._guard, args=(work,), daemon=True).start()

    def _guard(self, work):
        """Runs one listening loop and keeps a message for the user when its port is taken."""
        try:
            work()
        except OSError as e:
            Log.error("phone server", e)
            self.problem = "Another program uses port " + str(PORT) + ". Close it and start DashCam again."
    # endregion control

    # region loops
    def _accept(self):
        with socket.create_server((HOST, PORT)) as server:
            while True:
                connection, address = server.accept()
                if NetInfo.is_allowed(address[0]):
                    threading.Thread(target=self._talk, args=(connection,), daemon=True).start()
                else:
                    connection.close()

    def _answer_broadcasts(self):
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as server:
            server.bind((HOST, PORT))
            while True:
                try:
                    data, address = server.recvfrom(256)
                except ConnectionResetError:
                    continue
                reply = answer_to(self._get_secret(), data)
                if reply is not None and NetInfo.is_allowed(address[0]):
                    server.sendto(reply, address)

    def _talk(self, connection):
        """Serves one phone until it leaves."""
        session = None
        work = queue.Queue()
        try:
            with connection:
                connection.settimeout(SILENCE_S)
                connection.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                channel = SecureChannel(connection, self._get_secret())
                hello, _ = channel.receive()
                session = PhoneSession(channel, hello)
                session.send(self._listener.welcome(session))
                self._listener.on_phone(session, True)
                threading.Thread(target=self._answer, args=(session, work), daemon=True).start()
                while session.is_open:
                    self._take(session, work, *channel.receive())
        except (OSError, ValueError) as e:
            Log.error("phone left", e)
        finally:
            work.put(None)
            if session is not None:
                session.is_open = False
                self._listener.on_phone(session, False)

    @staticmethod
    def _take(session, work, head, body):
        """Passes answers on at once and leaves the rest to the other thread, so reading never waits for sending."""
        if "re" in head:
            session.take_answer(head, body)
        else:
            work.put((head, body))

    def _answer(self, session, work):
        """Handles what the phone asks and tells, in order, until the phone leaves."""
        while True:
            message = work.get()
            if message is None:
                return
            head, body = message
            try:
                answer = self._listener.on_message(session, head, body)
            except (OSError, KeyError, ValueError, TypeError) as e:
                Log.error("message from phone", e)
                answer = None
            if "id" in head:
                answer_head, answer_body = answer or ({}, b"")
                session.send({**answer_head, "re": head["id"]}, answer_body)
    # endregion loops
