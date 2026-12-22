"""Starts DashCam.exe with Windows, hidden in the tray, through the user's own Run key. Only for the built app."""

import sys
import winreg

import Log

TRAY = "--tray"
_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"
_NAME = "DashCamPc"


# region start
def command(path):
    """The command Windows runs for this exe."""
    return '"' + path + '" ' + TRAY


def is_on():
    """True when Windows starts this copy of DashCam."""
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, _KEY) as key:
            return winreg.QueryValueEx(key, _NAME)[0] == command(sys.executable)
    except OSError:
        return False


def set_on(on):
    """Adds or removes the entry."""
    if not getattr(sys, "frozen", False):
        return
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, _KEY, 0, winreg.KEY_SET_VALUE) as key:
            if on:
                winreg.SetValueEx(key, _NAME, 0, winreg.REG_SZ, command(sys.executable))
            else:
                winreg.DeleteValue(key, _NAME)
    except OSError as e:
        Log.error("start with Windows", e)
# endregion start
