"""Reads licence plates with FastALPR, and decides which readings are the same plate."""

import re
import pathlib
import statistics
from collections import Counter

import Paths

try:
    from fast_alpr import ALPR
    from fast_plate_ocr.inference import hub as reader_hub
    from open_image_models.detection.core import hub as finder_hub
except ImportError:
    ALPR = None

SMALLEST_SCORE = 0.7
FEWEST_READINGS = 2
_LOOKALIKES = str.maketrans("OQDIZSBG", "00012586")


# region text
def clean(text):
    """Returns the plate's letters and digits in upper case, or an empty string when it cannot be a plate."""
    plain = re.sub(r"[^A-Z0-9]", "", (text or "").upper())
    return plain if 5 <= len(plain) <= 9 and any(sign.isdigit() for sign in plain) else ""


def same_key(mark):
    """Returns a form in which signs that cameras mix up, such as O and 0, are equal."""
    return mark.translate(_LOOKALIKES)


def is_near(first, second):
    """True when two readings differ in at most one sign."""
    one, two = same_key(first), same_key(second)
    return len(one) == len(two) and sum(a != b for a, b in zip(one, two)) <= 1


def best_of(marks):
    """Returns the reading seen most often."""
    return Counter(marks).most_common(1)[0][0]
# endregion text


class Plates:
    """Finds plates in pictures. The models are loaded on first use."""

    is_ready = ALPR is not None

    def __init__(self):
        folder = pathlib.Path(Paths.in_app("models", "fast-alpr", "x")).parent
        reader_hub.MODEL_CACHE_DIR = folder
        finder_hub.MODEL_CACHE_DIR = folder
        self._reader = ALPR(detector_model="yolo-v9-t-384-license-plate-end2end", ocr_model="cct-xs-v2-global-model")

    # region reading
    def find(self, picture):
        """Returns [(mark, score, (left, top, right, bottom))] for a BGR picture."""
        found = []
        for result in self._reader.predict(picture):
            mark = clean(result.ocr.text) if result.ocr else ""
            score = self._score(result.ocr.confidence) if result.ocr else 0
            if mark and score >= SMALLEST_SCORE:
                box = result.detection.bounding_box
                found.append((mark, score, (box.x1, box.y1, box.x2, box.y2)))
        return found

    @staticmethod
    def _score(confidence):
        """FastALPR gives one number, or one per sign, depending on its version."""
        if isinstance(confidence, (int, float)):
            return float(confidence)
        return float(statistics.mean(confidence))
    # endregion reading
