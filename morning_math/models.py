"""The Item record that every source produces and every channel sends."""

import html
import re
from dataclasses import asdict, dataclass, field

HTML_TAGS = re.compile(r"</?(?:p|br|i|b|em|strong|sub|sup|a|div|span|ul|ol|li|code|pre)(?:\s+[\w-]+=[^>]*)?\s*/?>", re.I)


@dataclass
class Item:
    source: str
    id: str  # unique across all sources, e.g. "eprint:2026/3553"
    title: str
    link: str
    date: str  # ISO 8601, UTC
    authors: list[str] = field(default_factory=list)
    abstract: str = ""
    is_paper: bool = True  # only papers are matched to each other by title
    duplicate_of: dict | None = None  # {"title", "link"} of a likely earlier copy
    summary: str | None = None
    score: int | None = None

    def to_dict(self) -> dict:
        return asdict(self)


def clean(text: str | None) -> str:
    """Plain text on one line, with HTML tags and entities removed."""
    return " ".join(HTML_TAGS.sub(" ", html.unescape(text or "")).split())


def shorten(text: str, limit: int) -> str:
    if len(text) <= limit:
        return text
    return text[: limit - 1].rsplit(" ", 1)[0].rstrip(" ,;:.") + "…"
