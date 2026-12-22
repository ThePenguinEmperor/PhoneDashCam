"""Timestamped error output shared by all modules."""

import time


def error(context, e):
    """Prints an error with time and context; silent under pythonw, which has no console."""
    stamp = time.strftime("%H:%M:%S")
    print(stamp + " " + context + ": " + str(e))
