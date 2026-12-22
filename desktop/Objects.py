"""Finds people, cars, bikes and animals with YOLOX (Apache 2.0, from the OpenCV model zoo)."""

import os

import Paths

try:
    import cv2
    import numpy
except ImportError:
    cv2 = None

MODEL = "object_detection_yolox_2022nov.onnx"
LABELS = {0: "person", 1: "bicycle", 2: "car", 3: "motorcycle", 5: "bus", 7: "truck", 15: "cat", 16: "dog"}
SIDE = 640
SMALLEST_SCORE = 0.5


# region setup
def is_ready():
    """True when OpenCV and the model are installed."""
    return cv2 is not None and os.path.isfile(Paths.in_app("models", MODEL))
# endregion setup


class Objects:
    """Runs the model on the processor."""

    def __init__(self):
        self._net = cv2.dnn.readNet(Paths.in_app("models", MODEL))
        cells = []
        for stride in (8, 16, 32):
            count = SIDE // stride
            y, x = numpy.mgrid[0:count, 0:count]
            cells.append(numpy.stack((x.ravel(), y.ravel(), numpy.full(count * count, stride)), 1))
        self._cells = numpy.concatenate(cells).astype(numpy.float32)

    # region finding
    def find(self, picture):
        """Returns [(label, score, (left, top, right, bottom))] for a BGR picture."""
        height, width = picture.shape[:2]
        scale = SIDE / max(height, width)
        small = cv2.resize(picture, (round(width * scale), round(height * scale)))
        canvas = numpy.full((SIDE, SIDE, 3), 114, numpy.uint8)
        canvas[:small.shape[0], :small.shape[1]] = small
        self._net.setInput(cv2.dnn.blobFromImage(canvas, swapRB=True))
        rows = self._net.forward(self._net.getUnconnectedOutLayersNames())[0][0]
        return self._read(rows, scale)

    def _read(self, rows, scale):
        """Turns the model's numbers into boxes in the full picture."""
        strides = self._cells[:, 2:3]
        centers = (rows[:, :2] + self._cells[:, :2]) * strides / scale
        sizes = numpy.exp(rows[:, 2:4]) * strides / scale
        scores = rows[:, 4:5] * rows[:, 5:]
        kinds = scores.argmax(1)
        best = scores.max(1)
        wanted = numpy.flatnonzero((best >= SMALLEST_SCORE) & numpy.isin(kinds, list(LABELS)))
        boxes = numpy.concatenate((centers - sizes / 2, sizes), 1)[wanted]
        if not len(wanted):
            return []
        kept = cv2.dnn.NMSBoxesBatched(boxes.tolist(), best[wanted].tolist(), kinds[wanted].tolist(), SMALLEST_SCORE, 0.5)
        return [self._result(boxes[index], int(kinds[wanted[index]]), float(best[wanted[index]])) for index in kept]

    @staticmethod
    def _result(box, kind, score):
        left, top, width, height = (int(value) for value in box)
        return LABELS[kind], score, (left, top, left + width, top + height)
    # endregion finding
