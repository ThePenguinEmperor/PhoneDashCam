"""
Tests the encrypted link, the discovery answer and the address rules.

Run: python -m unittest tests.test_link -v
"""

import socket
import unittest
import threading

import NetInfo
import PhoneServer
import SecureChannel

SECRET = bytes(range(16))


# region helpers
def phone_side(connection, secret, head):
    """Plays the phone: sends its start value and one message."""
    start = b"p" * SecureChannel.START_BYTES
    connection.sendall(SecureChannel.MARK + start)
    pc_start = connection.recv(SecureChannel.START_BYTES, socket.MSG_WAITALL)
    key = SecureChannel.direction_key(secret, "phone", start, pc_start)
    sealed = SecureChannel.AesGcm.encrypt(key, SecureChannel.nonce(0), SecureChannel.pack(head, b"body"))
    connection.sendall(len(sealed).to_bytes(4, "big") + sealed)
# endregion helpers


class LinkTest(unittest.TestCase):
    """Covers who can talk to the PC."""

    # region tests
    def exchange(self, secret):
        """Returns what the PC receives from a phone with this secret."""
        phone, computer = socket.socketpair()
        with phone, computer:
            sender = threading.Thread(target=phone_side, args=(phone, secret, {"type": "hello"}))
            sender.start()
            try:
                return SecureChannel.SecureChannel(computer, SECRET).receive()
            finally:
                sender.join()

    def test_reads_a_message_from_a_paired_phone(self):
        """The right secret works."""
        self.assertEqual(({"type": "hello"}, b"body"), self.exchange(SECRET))

    def test_refuses_another_secret(self):
        """A wrong secret fails."""
        with self.assertRaises(SecureChannel.ChannelError):
            self.exchange(bytes(16))

    def test_answers_only_paired_phones(self):
        """A broadcast needs the right proof."""
        start = b"s" * PhoneServer.PROOF_BYTES
        good = PhoneServer.QUESTION + start + PhoneServer.proof(SECRET, b"find", start)
        self.assertTrue(PhoneServer.answer_to(SECRET, good).startswith(PhoneServer.ANSWER))
        self.assertIsNone(PhoneServer.answer_to(bytes(16), good))

    def test_keeps_two_home_addresses_and_one_tailscale(self):
        """The pairing code has room for three."""
        tailscale = ".".join(("100", "64", "0", "5"))
        found = NetInfo.best_hosts(["172.20.0.1", tailscale, "10.0.0.2", "192.168.1.4", "8.8.8.8"])
        self.assertEqual(["192.168.1.4", "172.20.0.1", tailscale], found)
    # endregion tests


if __name__ == "__main__":
    unittest.main()
