# DashCam for the PC

Works with the DashCam phone app. The phone and this PC talk only to each other, encrypted, on the home network or over Tailscale.

- Live: live view, light, start and stop, mark an event. The light goes off when the PC disconnects.
- History: every day as one line. Clips play one after the other. Export writes the untouched clip with its SHA-256.
- Events: crashes, hits, bumps, movement and tampering, with a picture.
- Seen: plates, people, vehicles and, if switched on, faces. Name a plate or face once; the name then shows everywhere.
- Settings: pairing, security camera settings, what to recognize, space for clips.

## Start

Needs Python 3.11 or later and `pip install -r requirements.txt`. Then double-click `Start.bat`.
Allow private networks when Windows Firewall asks, or the phone cannot reach the PC.

## Pair

Settings, Pair a phone. On the phone: Settings, Your PC, Scan code. The code is a secret: anyone who has it can connect.

If this PC has an address that it cannot find itself, put it in `secrets.properties` here: `pc_hosts=address1,address2`.

## Recognition

Not part of the basic install. It adds OpenCV, FastALPR and three models to a private `.venv` folder:

    python -m venv --system-site-packages .venv
    .venv\Scripts\python tools\SetupAi.py

FastALPR also downloads its own models on first use. Afterwards everything runs on this PC; no picture leaves it.

- Vehicles are told apart by plate only. Two cars without a readable plate are both just "car".
- Plates must be large and sharp. A wide lens reads only near ones.
- Face recognition is off until you switch it on, and makes mistakes. Check the law where you live before using it.

## Phone updates

Put a newer build in `phone-app` as `DashCam-<versionCode>.apk`. The phone then shows an update notification.

## Evidence

The phone writes each clip's SHA-256 in a chained log. The PC copies the log, and warns when old lines change.
This proves changes made after the copy, not that the phone itself was untouched.

## Licences

`AesGcm.py`, `Tray.py`, `Autostart.py`, `Log.py` and part of `NetInfo.py` come from PTTApp by the same author, and are published here under GPL-3.0.
The rest of PTTApp is not covered by this licence.
All code here is GPL-3.0, see the LICENSE file at the top of the repository.
Models: YOLOX (Apache 2.0), YuNet (MIT), SFace (Apache 2.0). FastALPR (MIT).
