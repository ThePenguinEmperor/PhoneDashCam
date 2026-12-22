"""
Encrypted messages between this PC and a paired phone; the counterpart of SecureChannel.kt.

Both sides send a random start value. Each direction gets its own AES-256-GCM key from the shared secret and both values,
and counts its messages, so nobody without the secret can read, change, replay or join the connection.
"""

import hmac
import json
import struct
import hashlib
import secrets
import threading

import AesGcm

MARK = b"DCL1"
START_BYTES = 32
MOST_BYTES = 4 * 1024 * 1024


class ChannelError(OSError):
    """The other side has no valid key or sent something unusable."""


# region keys
def direction_key(secret, side, phone_start, pc_start):
    """The key for messages sent by 'phone' or 'pc'."""
    return hmac.new(secret, side.encode("ascii") + phone_start + pc_start, hashlib.sha256).digest()


def nonce(count):
    """The 12 byte nonce of the message with this number."""
    return struct.pack(">IQ", 0, count)


def pack(head, body):
    """Joins the named values and the raw bytes of a message."""
    text = json.dumps(head).encode("ascii")
    return struct.pack(">I", len(text)) + text + body


def unpack(plain):
    """Splits a message into (head, body)."""
    if len(plain) < 4:
        raise ChannelError("bad message head")
    size = struct.unpack(">I", plain[:4])[0]
    if size > len(plain) - 4:
        raise ChannelError("bad message head")
    try:
        head = json.loads(plain[4:4 + size])
    except ValueError as e:
        raise ChannelError("bad message text") from e
    if not isinstance(head, dict):
        raise ChannelError("bad message text")
    return head, plain[4 + size:]
# endregion keys


class SecureChannel:
    """The PC's end of one connection, over a connected socket."""

    def __init__(self, connection, secret):
        self._connection = connection
        self._lock = threading.Lock()
        self._sent = 0
        self._received = 0
        if self._read(len(MARK)) != MARK:
            raise ChannelError("not a DashCam phone")
        phone_start = self._read(START_BYTES)
        pc_start = secrets.token_bytes(START_BYTES)
        connection.sendall(pc_start)
        self._send_key = direction_key(secret, "pc", phone_start, pc_start)
        self._receive_key = direction_key(secret, "phone", phone_start, pc_start)

    # region messages
    def send(self, head, body=b""):
        """Sends one message. Safe to call from any thread."""
        with self._lock:
            sealed = AesGcm.encrypt(self._send_key, nonce(self._sent), pack(head, body))
            self._sent += 1
            self._connection.sendall(struct.pack(">I", len(sealed)) + sealed)

    def receive(self):
        """Waits for the next message and returns (head, body)."""
        size = struct.unpack(">I", self._read(4))[0]
        if not 0 < size <= MOST_BYTES:
            raise ChannelError("bad message size")
        plain = AesGcm.decrypt(self._receive_key, nonce(self._received), self._read(size))
        self._received += 1
        if plain is None:
            raise ChannelError("wrong key or changed data")
        return unpack(plain)
    # endregion messages

    def _read(self, size):
        """Reads exactly size bytes, or fails when the connection ends."""
        data = bytearray()
        while len(data) < size:
            piece = self._connection.recv(size - len(data))
            if not piece:
                raise ChannelError("connection ended")
            data += piece
        return bytes(data)
