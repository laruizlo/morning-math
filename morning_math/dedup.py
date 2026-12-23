"""Recognises a paper that was already sent, even from another site."""

from difflib import SequenceMatcher

from .filters import plain
from .models import Item

NEAR_MISS = 0.9


def title_key(title: str) -> str:
    return plain(title).replace(" ", "")


def author_key(authors: list[str]) -> str:
    return plain(authors[0]) if authors else ""


def find_earlier(item: Item, seen: dict[str, dict]) -> tuple[str, dict] | None:
    """Returns ("same" or "near", the earlier entry), or None for a new item."""
    title, author = title_key(item.title), author_key(item.authors)
    if not item.is_paper or not title or not author:
        return None
    best, best_ratio = None, NEAR_MISS
    for entry in seen.values():
        if not entry["is_paper"] or author_key(entry["authors"]) != author:
            continue
        other = title_key(entry["title"])
        if other == title:
            return "same", entry
        ratio = SequenceMatcher(None, title, other, autojunk=False).ratio()
        if ratio >= best_ratio:
            best, best_ratio = entry, ratio
    return ("near", best) if best else None
