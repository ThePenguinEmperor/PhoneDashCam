"""
Finds faces with YuNet (MIT) and compares them with SFace (Apache 2.0), both from the OpenCV model zoo.
Runs only on this PC, and only when the user switched it on.
"""

import os

import Paths

try:
    import cv2
    import numpy
except ImportError:
    cv2 = None

FINDER = "face_detection_yunet_2023mar.onnx"
COMPARER = "face_recognition_sface_2021dec.onnx"
SMALLEST_SIDE = 48
SAME_FACE = 0.45


# region setup
def is_ready():
    """True when OpenCV and both models are installed."""
    return cv2 is not None and all(os.path.isfile(Paths.in_app("models", name)) for name in (FINDER, COMPARER))


def likeness(first, second):
    """Returns how alike two face prints (bytes) are; 1 is the same picture."""
    one, two = (numpy.frombuffer(data, numpy.float32) for data in (first, second))
    return float(one @ two / (numpy.linalg.norm(one) * numpy.linalg.norm(two) + 1e-9))


def blend(old, new):
    """Moves a stored print a little towards a new sighting."""
    one, two = (numpy.frombuffer(data, numpy.float32) for data in (old, new))
    return (one * 0.9 + two * 0.1).astype(numpy.float32).tobytes()
# endregion setup


class Faces:
    """Finds faces that are large and sharp enough to compare."""

    def __init__(self):
        self._finder = cv2.FaceDetectorYN.create(Paths.in_app("models", FINDER), "", (320, 320), 0.85)
        self._comparer = cv2.FaceRecognizerSF.create(Paths.in_app("models", COMPARER), "")

    # region finding
    def find(self, picture):
        """Returns [(print bytes, score, (left, top, right, bottom))] for a BGR picture."""
        self._finder.setInputSize((picture.shape[1], picture.shape[0]))
        rows = self._finder.detect(picture)[1]
        found = []
        for row in rows if rows is not None else []:
            left, top, width, height = (int(value) for value in row[:4])
            if min(width, height) < SMALLEST_SIDE:
                continue
            values = self._comparer.feature(self._comparer.alignCrop(picture, row)).flatten()
            values = (values / (numpy.linalg.norm(values) + 1e-9)).astype(numpy.float32)
            found.append((values.tobytes(), float(row[14]), (left, top, left + width, top + height)))
        return found
    # endregion finding
