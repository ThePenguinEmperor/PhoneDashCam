"""
Installs the recognition parts into this program's own .venv folder and gets the models, each checked by SHA-256.

Run: .venv\\Scripts\\python tools\\SetupAi.py
"""

import os
import sys
import hashlib
import subprocess
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ZOO = "https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/"
MODELS = (
    ("object_detection_yolox/object_detection_yolox_2022nov.onnx", "c5c2d13e59ae883e6af3b45daea64af4833a4951c92d116ec270d9ddbe998063"),
    ("face_detection_yunet/face_detection_yunet_2023mar.onnx", "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4"),
    ("face_recognition_sface/face_recognition_sface_2021dec.onnx", "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79"),
)


# region steps
def get_model(address, sha256):
    """Downloads one model unless it is already here."""
    path = os.path.join(ROOT, "models", address.split("/")[-1])
    if os.path.isfile(path):
        return
    print("Getting " + os.path.basename(path))
    with urllib.request.urlopen(ZOO + address, timeout=60) as answer:
        data = answer.read()
    if hashlib.sha256(data).hexdigest() != sha256:
        raise SystemExit("The file does not match its checksum: " + address)
    with open(path, "wb") as file:
        file.write(data)


def main():
    """Installs the packages, then the models."""
    if sys.prefix == sys.base_prefix:
        raise SystemExit("Run this with .venv\\Scripts\\python, so nothing is installed for other programs.")
    subprocess.run([sys.executable, "-m", "pip", "install", "-r", os.path.join(ROOT, "requirements-ai.txt")], check=True)
    os.makedirs(os.path.join(ROOT, "models"), exist_ok=True)
    for address, sha256 in MODELS:
        get_model(address, sha256)
    print("Ready. Start DashCam again.")
# endregion steps


if __name__ == "__main__":
    main()
