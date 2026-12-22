"""Checks the phone's evidence log, in which every clip's SHA-256 is chained to the clip before it."""

import hashlib


# region chain
def parse(text):
    """Returns the log's lines as (name, bytes, sha256, seal) tuples of text."""
    rows = [tuple(line.split("|")) for line in text.splitlines() if line]
    return [row for row in rows if len(row) == 4]


def is_whole(text):
    """True when every line of the log fits the line before it."""
    before = ""
    rows = parse(text)
    if len(rows) != len([line for line in text.splitlines() if line]):
        return False
    for name, size, sha256, seal in rows:
        if hashlib.sha256((before + "|" + name + "|" + size + "|" + sha256).encode("ascii")).hexdigest() != seal:
            return False
        before = seal
    return True


def continues(old, new):
    """True when the new log only adds lines to the copy kept from before."""
    return new.startswith(old)


def checksums(text):
    """Returns {clip name: sha256}."""
    return {name: sha256 for name, size, sha256, seal in parse(text)}


def file_sha256(path):
    """Returns the SHA-256 of a file as lower case hex."""
    with open(path, "rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()
# endregion chain
