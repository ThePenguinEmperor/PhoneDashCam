"""
Tests the clip database, the backup check and the evidence chain.

Run: python -m unittest tests.test_library -v
"""

import hashlib
import unittest

import Evidence
from Library import Library


# region helpers
def clip(name, start, events=()):
    """Returns a clip as the phone lists it."""
    return {"name": name, "start": start, "end": start + 1000, "bytes": 10, "saved": False, "events": list(events)}


def log(*names):
    """Returns a well chained evidence log."""
    text, before = "", ""
    for name in names:
        facts = name + "|1|ff"
        before = hashlib.sha256((before + "|" + facts).encode("ascii")).hexdigest()
        text += facts + "|" + before + "\n"
    return text
# endregion helpers


class LibraryTest(unittest.TestCase):
    """Covers order, names and clean-up."""

    def setUp(self):
        self.library = Library(":memory:")

    # region tests
    def test_copies_clips_with_events_first(self):
        """A pinned event moves its clip to the front."""
        event = {"time": 900500, "reason": "Crash", "pinned": True}
        self.library.take_list("p", [clip("a", 0), clip("b", 900000, [event])])
        self.assertEqual(["b", "a"], [row["name"] for row in self.library.missing("p")])

    def test_deleted_copies_are_not_fetched_again(self):
        """Making room does not start a new download."""
        self.library.take_list("p", [clip("a", 0)])
        self.library.set_copied(1, "no such file", "ff")
        self.library.make_room(0)
        self.assertEqual([], self.library.missing("p"))

    def test_a_name_shows_on_every_sighting(self):
        """Naming once is enough."""
        thing = self.library.add_thing("plate", "AB12345", None)
        for time in (1, 2):
            self.library.add_sighting({"clip": 1, "thing": thing, "kind": "plate", "label": "AB12345", "first": time, "last": time})
        self.library.set_name(thing, "Neighbor")
        self.assertEqual([("Neighbor", 2)], [(row["title"], row["times"]) for row in self.library.seen("neigh", "")])

    def test_finds_changed_evidence(self):
        """A changed or shortened log is noticed."""
        whole = log("a", "b")
        self.assertTrue(Evidence.is_whole(whole))
        self.assertFalse(Evidence.is_whole(whole.replace("a|1", "a|2")))
        self.assertFalse(Evidence.continues(whole, log("a")))
    # endregion tests


if __name__ == "__main__":
    unittest.main()
