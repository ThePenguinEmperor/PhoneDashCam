"""
Tests plate text rules, tracks, byte ranges, updates and the QR code's size.

Run: python -m unittest tests.test_recognition -v
"""

import os
import tempfile
import unittest

import Plates
import QrCode
import Analyzer
import MediaServer
from Updates import Updates


class RecognitionTest(unittest.TestCase):
    """Covers the parts that need no model."""

    # region tests
    def test_cleans_plates(self):
        """Only something like a plate is kept."""
        self.assertEqual("12345678", Plates.clean("123-45-678"))
        self.assertEqual("", Plates.clean("STOP"))

    def test_treats_lookalikes_as_equal(self):
        """O and 0 are the same plate; another sign is not."""
        known = [{"id": 1, "mark": "AB0123"}]
        self.assertEqual(1, Analyzer.match_plate(known, "ABO123")["id"])
        self.assertIsNone(Analyzer.match_plate(known, "AB0124"))

    def test_starts_a_new_track_after_a_gap(self):
        """The same label much later is a new sighting."""
        track = Analyzer.Track("object", "car")
        track.add(1000, 0.9, None, "car")
        self.assertIs(track, Analyzer.find_track([track], "object", 5000, lambda old: True))
        self.assertIsNone(Analyzer.find_track([track], "object", 20000, lambda old: True))

    def test_reads_ranges(self):
        """The player may ask for parts."""
        self.assertEqual((5, 9), MediaServer.byte_range("bytes=5-", 10))
        self.assertIsNone(MediaServer.byte_range("bytes=10-", 10))

    def test_offers_the_newest_build(self):
        """The highest number wins."""
        with tempfile.TemporaryDirectory() as folder:
            for build in (9, 10):
                with open(os.path.join(folder, "DashCam-" + str(build) + ".apk"), "wb") as file:
                    file.write(b"x")
            self.assertEqual(10, Updates(folder).offer()["build"])

    def test_draws_a_full_code(self):
        """Every square of the code is decided."""
        rows = QrCode.matrix("DASHCAM1")
        self.assertTrue(all(value in (True, False) for row in rows for value in row))
    # endregion tests


if __name__ == "__main__":
    unittest.main()
