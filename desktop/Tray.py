"""System tray icon through the Win32 shell API, on its own thread with its own message loop."""

import ctypes
import threading
from ctypes import wintypes

_WM_DESTROY = 0x0002
_WM_CLOSE = 0x0010
_WM_LBUTTONUP = 0x0202
_WM_RBUTTONUP = 0x0205
_WM_TRAY = 0x8001
WM_SHOW = 0x8002
CLASS_NAME = "DashCamTray"
_NIM_ADD, _NIM_MODIFY, _NIM_DELETE = 0, 1, 2
_NIF_MESSAGE, _NIF_ICON, _NIF_TIP, _NIF_INFO = 1, 2, 4, 16
_TPM_RETURNCMD_NONOTIFY = 0x0180
_IDI_APPLICATION = 32512
_IMAGE_ICON = 1
_LR_LOADFROMFILE = 0x0010
_SM_CXSMICON = 49
_LRESULT = ctypes.c_ssize_t
_WNDPROC = ctypes.WINFUNCTYPE(_LRESULT, wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM)
_user32 = ctypes.WinDLL("user32")
_shell32 = ctypes.WinDLL("shell32")
_user32.DefWindowProcW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
_user32.DefWindowProcW.restype = _LRESULT
_user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
_user32.CreateWindowExW.restype = wintypes.HWND
_user32.FindWindowW.restype = wintypes.HWND
_user32.LoadIconW.restype = wintypes.HICON
_user32.LoadImageW.restype = wintypes.HANDLE
_user32.CreatePopupMenu.restype = wintypes.HMENU
_user32.TrackPopupMenu.argtypes = [wintypes.HMENU, wintypes.UINT, ctypes.c_int, ctypes.c_int, ctypes.c_int, wintypes.HWND, ctypes.c_void_p]


# region win_structures
class _WndClass(ctypes.Structure):
    """WNDCLASSW."""
    _fields_ = [("style", wintypes.UINT), ("proc", _WNDPROC), ("cls_extra", ctypes.c_int), ("wnd_extra", ctypes.c_int),
                ("instance", wintypes.HINSTANCE), ("icon", wintypes.HICON), ("cursor", wintypes.HANDLE),
                ("background", wintypes.HBRUSH), ("menu_name", wintypes.LPCWSTR), ("class_name", wintypes.LPCWSTR)]


class _NotifyIconData(ctypes.Structure):
    """NOTIFYICONDATAW."""
    _fields_ = [("size", wintypes.DWORD), ("window", wintypes.HWND), ("id", wintypes.UINT), ("flags", wintypes.UINT),
                ("callback", wintypes.UINT), ("icon", wintypes.HICON), ("tip", wintypes.WCHAR * 128),
                ("state", wintypes.DWORD), ("state_mask", wintypes.DWORD), ("info", wintypes.WCHAR * 256),
                ("version", wintypes.UINT), ("info_title", wintypes.WCHAR * 64), ("info_flags", wintypes.DWORD),
                ("guid", ctypes.c_byte * 16), ("balloon_icon", wintypes.HICON)]

# endregion win_structures


class Tray:
    """
    Tray icon from an .ico file (Windows default icon if missing): left click shows the window, right click opens a menu.
    A WM_SHOW message to its hidden window, sent by a second launch, also shows the window.
    menu_items() returns (id, label) pairs; on_command(id) runs on the tray thread, so it must only queue work.
    """

    def __init__(self, tip, icon_path, menu_items, on_command):
        self._tip = tip
        self._icon_path = icon_path
        self._menu_items = menu_items
        self._on_command = on_command
        self._window = None
        self._data = None
        self._proc = _WNDPROC(self._window_proc)
        threading.Thread(target=self._run, daemon=True).start()

    # region api
    def set_tip(self, tip):
        """Changes the hover text."""
        self._tip = tip
        if self._data is not None:
            self._data.tip = tip[:127]
            _shell32.Shell_NotifyIconW(_NIM_MODIFY, ctypes.byref(self._data))

    def notify(self, title, text):
        """Shows a Windows notification."""
        if self._data is None:
            return
        self._data.flags |= _NIF_INFO
        self._data.info_title = title[:63]
        self._data.info = text[:255]
        _shell32.Shell_NotifyIconW(_NIM_MODIFY, ctypes.byref(self._data))
        self._data.flags &= ~_NIF_INFO

    def close(self):
        """Removes the icon and ends the tray thread."""
        if self._window is not None:
            _user32.PostMessageW(self._window, _WM_CLOSE, 0, 0)
    # endregion api

    @staticmethod
    def show_running():
        """Asks an already running instance to show its window; False when none is found."""
        window = _user32.FindWindowW(CLASS_NAME, None)
        if not window:
            return False
        _user32.PostMessageW(window, WM_SHOW, 0, 0)
        return True

    # region message_loop
    def _run(self):
        instance = ctypes.windll.kernel32.GetModuleHandleW(None)
        _user32.RegisterClassW(ctypes.byref(_WndClass(0, self._proc, 0, 0, instance, None, None, None, None, CLASS_NAME)))
        self._window = _user32.CreateWindowExW(0, CLASS_NAME, "DashCam", 0, 0, 0, 0, 0, None, None, instance, None)
        size = _user32.GetSystemMetrics(_SM_CXSMICON)
        icon = _user32.LoadImageW(None, self._icon_path, _IMAGE_ICON, size, size, _LR_LOADFROMFILE)
        icon = icon or _user32.LoadIconW(None, ctypes.c_void_p(_IDI_APPLICATION))
        self._data = _NotifyIconData(ctypes.sizeof(_NotifyIconData), self._window, 1, _NIF_MESSAGE | _NIF_ICON | _NIF_TIP, _WM_TRAY, icon, self._tip[:127])
        _shell32.Shell_NotifyIconW(_NIM_ADD, ctypes.byref(self._data))
        message = wintypes.MSG()
        while _user32.GetMessageW(ctypes.byref(message), None, 0, 0) > 0:
            _user32.TranslateMessage(ctypes.byref(message))
            _user32.DispatchMessageW(ctypes.byref(message))

    def _window_proc(self, window, message, wparam, lparam):
        if message == _WM_TRAY and lparam == _WM_LBUTTONUP:
            self._on_command("show")
        elif message == WM_SHOW:
            self._on_command("show")
        elif message == _WM_TRAY and lparam == _WM_RBUTTONUP:
            self._show_menu(window)
        elif message == _WM_DESTROY:
            _shell32.Shell_NotifyIconW(_NIM_DELETE, ctypes.byref(self._data))
            _user32.PostQuitMessage(0)
        return _user32.DefWindowProcW(window, message, wparam, lparam)

    def _show_menu(self, window):
        """Shows the menu at the cursor; the window must be in front or the menu will not close."""
        items = self._menu_items()
        menu = _user32.CreatePopupMenu()
        for index, (command, label) in enumerate(items):
            _user32.AppendMenuW(menu, 0, index + 1, label)
        point = wintypes.POINT()
        _user32.GetCursorPos(ctypes.byref(point))
        _user32.SetForegroundWindow(window)
        chosen = _user32.TrackPopupMenu(menu, _TPM_RETURNCMD_NONOTIFY, point.x, point.y, 0, window, None)
        _user32.DestroyMenu(menu)
        if chosen > 0:
            self._on_command(items[chosen - 1][0])
    # endregion message_loop
