"""Local English spelling for recognized ink. Suggestions run only for the tapped word."""
from functools import lru_cache
from itertools import islice

from spylls.hunspell import Dictionary


@lru_cache(maxsize=1)
def _dictionary():
    return Dictionary.from_files("en_US")


@lru_cache(maxsize=2048)
def _known(word):
    return _dictionary().lookup(word.replace("’", "'"))


def unknown(words):
    return [word for word in words if not _known(word)]


@lru_cache(maxsize=128)
def suggestions(word):
    return list(islice(_dictionary().suggest(word.replace("’", "'")), 3))
