"""Where the app keeps its files."""

import os
import sys


# region paths
def app_folder():
    """The folder of the program, or of DashCam.exe when built."""
    here = sys.executable if getattr(sys, "frozen", False) else __file__
    return os.path.dirname(os.path.abspath(here))


def resource(*parts):
    """Path of a bundled file, inside the exe's unpack folder when built."""
    base = getattr(sys, "_MEIPASS", app_folder())
    return os.path.join(base, *parts)


def in_app(*parts):
    """Path inside the program's folder; the last folder is created when missing."""
    path = os.path.join(app_folder(), *parts)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    return path
# endregion paths
