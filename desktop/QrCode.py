"""
Draws the pairing text as a QR code. Always version 5 with error correction L, which holds 106 bytes and is one block,
so none of the tables for other sizes are needed.
"""

SIDE = 37
MOST_BYTES = 106
_DATA_WORDS = 108
_CHECK_WORDS = 26
_FORMAT = 0b111011111000100


# region numbers
def _powers():
    """Powers of 2 in the number field that QR codes use, and their inverse table."""
    power, logs, value = [0] * 512, [0] * 256, 1
    for index in range(255):
        power[index] = power[index + 255] = value
        logs[value] = index
        value = value << 1 ^ (0x11D if value & 0x80 else 0)
    return power, logs


def check_words(data):
    """Returns the Reed-Solomon check bytes for the data bytes."""
    power, logs = _powers()
    factors = [1]
    for step in range(_CHECK_WORDS):
        longer = factors + [0]
        for index, factor in enumerate(factors):
            longer[index + 1] ^= power[logs[factor] + step]
        factors = longer
    rest = list(data) + [0] * _CHECK_WORDS
    for index in range(len(data)):
        lead = rest[index]
        for offset, factor in enumerate(factors):
            rest[index + offset] ^= power[logs[factor] + logs[lead]] if lead else 0
    return rest[-_CHECK_WORDS:]


def words(text):
    """Returns all bytes of the code: the text with its length, filling, and check bytes."""
    raw = text.encode("ascii")
    if len(raw) > MOST_BYTES:
        raise ValueError("too long for this QR code")
    bits = "0100" + format(len(raw), "08b") + "".join(format(value, "08b") for value in raw) + "0000"
    data = [int(bits[index:index + 8], 2) for index in range(0, len(bits), 8)]
    data += [(0xEC, 0x11)[index % 2] for index in range(_DATA_WORDS - len(data))]
    return data + check_words(data)
# endregion numbers


# region drawing
def _square(grid, row, column, size):
    """Draws nested squares around a center: 9 wide with a light border for corners, 5 wide for the small mark."""
    for y in range(max(0, row - size), min(SIDE, row + size + 1)):
        for x in range(max(0, column - size), min(SIDE, column + size + 1)):
            distance = max(abs(y - row), abs(x - column))
            grid[y][x] = distance not in (4, 2) if size == 4 else distance != 1


def _format_places():
    """Yields the two places of each of the 15 format bits, highest bit first."""
    first = [(8, 0), (8, 1), (8, 2), (8, 3), (8, 4), (8, 5), (8, 7), (8, 8), (7, 8), (5, 8), (4, 8), (3, 8), (2, 8), (1, 8), (0, 8)]
    second = [(SIDE - 1 - index, 8) for index in range(7)] + [(8, SIDE - 8 + index) for index in range(8)]
    return zip(first, second)


def matrix(text):
    """Returns the code as rows of True for dark and False for light."""
    grid = [[None] * SIDE for _ in range(SIDE)]
    for row, column in ((3, 3), (3, SIDE - 4), (SIDE - 4, 3)):
        _square(grid, row, column, 4)
    _square(grid, 30, 30, 2)
    for index in range(8, SIDE - 8):
        grid[6][index] = grid[index][6] = index % 2 == 0
    for index, places in enumerate(_format_places()):
        for row, column in places:
            grid[row][column] = bool(_FORMAT >> (14 - index) & 1)
    grid[SIDE - 8][8] = True
    bits = "".join(format(word, "08b") for word in words(text)) + "0000000"
    _fill(grid, iter(bits))
    return grid


def _fill(grid, bits):
    """Places the bits in the zigzag order of the standard, with mask 0."""
    columns = [column for column in range(SIDE - 1, 0, -2) if column > 6] + [5, 3, 1]
    for turn, right in enumerate(columns):
        rows = range(SIDE) if turn % 2 else range(SIDE - 1, -1, -1)
        for row in rows:
            for column in (right, right - 1):
                if grid[row][column] is None:
                    grid[row][column] = (next(bits) == "1") != ((row + column) % 2 == 0)


def svg(text):
    """Returns the code as an SVG picture with the light border that scanners need."""
    size = SIDE + 8
    dark = "".join("M" + str(x + 4) + " " + str(y + 4) + "h1v1h-1z" for y, row in enumerate(matrix(text)) for x, on in enumerate(row) if on)
    return ('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ' + str(size) + " " + str(size) + '" shape-rendering="crispEdges">'
            '<path fill="#fff" d="M0 0h' + str(size) + "v" + str(size) + "h-" + str(size) + 'z"/><path fill="#000" d="' + dark + '"/></svg>')
# endregion drawing
