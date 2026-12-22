"""
Draws DashCam.ico: a white ring with a red dot, like the phone app's icon.

Run: python tools\\MakeIcon.py
"""

import os

from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SIDE = 256


# region drawing
def draw():
    """Returns the icon as a picture."""
    picture = Image.new("RGBA", (SIDE, SIDE), (0, 0, 0, 0))
    pen = ImageDraw.Draw(picture)
    pen.ellipse((4, 4, SIDE - 4, SIDE - 4), fill="#1a2027")
    pen.ellipse((44, 44, SIDE - 44, SIDE - 44), outline="#e8edf2", width=22)
    pen.ellipse((92, 92, SIDE - 92, SIDE - 92), fill="#e5484d")
    return picture


def main():
    """Writes the file with all usual sizes."""
    sizes = [(16, 16), (24, 24), (32, 32), (48, 48), (256, 256)]
    draw().save(os.path.join(ROOT, "DashCam.ico"), sizes=sizes)
# endregion drawing


if __name__ == "__main__":
    main()
