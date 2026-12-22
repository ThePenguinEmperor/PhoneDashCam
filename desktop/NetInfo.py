"""Addresses of this PC that a paired phone can use."""

import os
import socket
import ctypes
import ipaddress
from ctypes import wintypes

import Log

_DISCONNECTED = 0x0008
_TAILSCALE = ipaddress.ip_network((100 << 24 | 64 << 16, 10))


class _IpAddrRow(ctypes.Structure):
    """MIB_IPADDRROW: addresses are stored in network byte order."""
    _fields_ = [("addr", wintypes.DWORD), ("index", wintypes.DWORD), ("mask", wintypes.DWORD),
                ("bcast", wintypes.DWORD), ("reasm", wintypes.DWORD), ("unused", wintypes.USHORT), ("type", wintypes.USHORT)]


# region addresses
def ipv4_addresses():
    """Returns the address of each connected IPv4 interface, loopback excluded."""
    iphlpapi = ctypes.windll.iphlpapi
    size = wintypes.ULONG(0)
    iphlpapi.GetIpAddrTable(None, ctypes.byref(size), False)
    if size.value == 0:
        return []
    buffer = ctypes.create_string_buffer(size.value)
    if iphlpapi.GetIpAddrTable(buffer, ctypes.byref(size), False) != 0:
        return []
    count = wintypes.DWORD.from_buffer(buffer).value
    result = []
    for row in (_IpAddrRow * count).from_buffer(buffer, 4):
        address = ipaddress.IPv4Address(socket.ntohl(row.addr))
        if not (address.is_loopback or address.is_link_local or address.is_unspecified or row.type & _DISCONNECTED):
            result.append(str(address))
    return result


def is_allowed(address):
    """True for this PC, home network and Tailscale addresses."""
    ip = ipaddress.ip_address(address)
    return ip.is_loopback or ip.is_private or ip in _TAILSCALE


def in_order(addresses):
    """Puts home network addresses (192.168 first) before the Tailscale ones, each once."""
    usable = [address for address in dict.fromkeys(addresses) if is_allowed(address)]
    return sorted(usable, key=lambda address: (ipaddress.ip_address(address) in _TAILSCALE, not address.startswith("192.168.")))


def best_hosts(addresses):
    """Returns at most two home network addresses and one Tailscale address, which is what a pairing code can hold."""
    ordered = in_order(addresses)
    far = [address for address in ordered if ipaddress.ip_address(address) in _TAILSCALE]
    near = [address for address in ordered if address not in far]
    return near[:2] + far[:1]


def extra_hosts(path):
    """Reads more addresses of this PC from the pc_hosts line of a secrets.properties file, if there is one."""
    if not os.path.isfile(path):
        return []
    try:
        with open(path, encoding="ascii") as file:
            pairs = [line.split("=", 1) for line in file if "=" in line and not line.startswith("#")]
        values = {name.strip(): value.strip() for name, value in pairs}
        found = [host.strip() for host in values.get("pc_hosts", "").split(",") if host.strip()]
        return [host for host in found if is_allowed(host)]
    except (OSError, ValueError) as e:
        Log.error("secrets.properties", e)
        return []
# endregion addresses
