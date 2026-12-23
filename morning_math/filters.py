"""Keyword and author filters."""

import re
import unicodedata

from .config import Filter
from .models import Item


def matches(rules: Filter, item: Item) -> bool:
    if any(_same_author(wanted, author) for wanted in rules.authors for author in item.authors):
        return True
    if not (rules.any or rules.all or rules.none):
        return not rules.authors
    text = f"{item.title} {item.abstract}"
    return (
        (not rules.any or any(_contains(text, word) for word in rules.any))
        and all(_contains(text, word) for word in rules.all)
        and not any(_contains(text, word) for word in rules.none)
    )


def _contains(text: str, keyword: str) -> bool:
    """Whole words, ignoring case. Plurals match, and * stands for any ending."""
    words = []
    for word in re.split(r"[\s-]+", keyword.strip()):
        pattern = re.escape(word).replace(r"\*", r"\w*")
        if word.endswith("y"):
            pattern = pattern[:-1] + "(?:y|ies)"
        words.append(pattern)
    phrase = r"[\s-]+".join(words)
    return re.search(rf"(?<!\w){phrase}(?:s|es)?(?!\w)", text, re.I) is not None


def _same_author(wanted: str, author: str) -> bool:
    """Every part of the wanted name appears, so "Ada Lovelace" finds "Ada B. Lovelace"."""
    parts = set(plain(wanted).split())
    return bool(parts) and parts <= set(plain(author).split())


def plain(text: str) -> str:
    """Lowercase words without accents or punctuation."""
    text = unicodedata.normalize("NFKD", text.replace("ı", "i").replace("ł", "l").replace("ø", "o"))
    text = "".join(char for char in text if not unicodedata.combining(char)).lower()
    return " ".join(re.sub(r"[^\w\s]|_", " ", text).split())
