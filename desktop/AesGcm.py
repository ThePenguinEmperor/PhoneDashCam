"""AES-GCM through the Windows CNG (bcrypt) API, so no third-party package is needed."""

import ctypes
from ctypes import wintypes

TAG_BYTES = 16
_bcrypt = ctypes.WinDLL("bcrypt")


class _AuthInfo(ctypes.Structure):
    """BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO."""
    _fields_ = [("size", wintypes.ULONG), ("version", wintypes.ULONG),
                ("nonce", ctypes.c_void_p), ("nonce_size", wintypes.ULONG),
                ("auth_data", ctypes.c_void_p), ("auth_size", wintypes.ULONG),
                ("tag", ctypes.c_void_p), ("tag_size", wintypes.ULONG),
                ("mac_context", ctypes.c_void_p), ("mac_size", wintypes.ULONG),
                ("aad_size", wintypes.ULONG), ("data_size", ctypes.c_ulonglong), ("flags", wintypes.ULONG)]


# region api
def encrypt(key, nonce, plain):
    """Returns cipher text followed by the 16 byte tag, like Java's AES/GCM/NoPadding."""
    tag = ctypes.create_string_buffer(TAG_BYTES)
    out = _crypt(_bcrypt.BCryptEncrypt, key, nonce, plain, tag)
    return None if out is None else out + tag.raw


def decrypt(key, nonce, data):
    """Returns the plain text, or None when the data was changed or the key is wrong."""
    if len(data) < TAG_BYTES:
        return None
    tag = ctypes.create_string_buffer(data[-TAG_BYTES:], TAG_BYTES)
    return _crypt(_bcrypt.BCryptDecrypt, key, nonce, data[:-TAG_BYTES], tag)
# endregion api


# region cng
def _crypt(function, key, nonce, data, tag):
    """Runs one BCryptEncrypt or BCryptDecrypt call in GCM mode; None on any failure."""
    algorithm = ctypes.c_void_p()
    handle = ctypes.c_void_p()
    mode = "ChainingModeGCM"
    _bcrypt.BCryptOpenAlgorithmProvider(ctypes.byref(algorithm), "AES", None, 0)
    _bcrypt.BCryptSetProperty(algorithm, "ChainingMode", ctypes.c_wchar_p(mode), (len(mode) + 1) * 2, 0)
    _bcrypt.BCryptGenerateSymmetricKey(algorithm, ctypes.byref(handle), None, 0, key, len(key), 0)
    nonce_buffer = ctypes.create_string_buffer(nonce, len(nonce))
    info = _AuthInfo(ctypes.sizeof(_AuthInfo), 1, ctypes.cast(nonce_buffer, ctypes.c_void_p), len(nonce),
                     None, 0, ctypes.cast(tag, ctypes.c_void_p), TAG_BYTES)
    out = ctypes.create_string_buffer(max(len(data), 1))
    written = wintypes.ULONG()
    status = function(handle, data, len(data), ctypes.byref(info), None, 0, out, len(data), ctypes.byref(written), 0)
    _bcrypt.BCryptDestroyKey(handle)
    _bcrypt.BCryptCloseAlgorithmProvider(algorithm, 0)
    return out.raw[:written.value] if status == 0 else None
# endregion cng
