"""arXiv, through its RSS feeds. A feed holds one announcement day."""

import re
from datetime import datetime

from ..config import Source
from ..http import Http
from ..models import Item, clean
from . import published, read_feed

URL = "https://rss.arxiv.org/rss/"


def fetch(source: Source, since: datetime | None, http: Http) -> list[Item]:
    response = http.get(URL + "+".join(source.options["categories"]))
    items = []
    for entry in read_feed(response.content, "rss.arxiv.org"):
        if entry.get("arxiv_announce_type") not in ("new", "cross"):
            continue  # replacements of older papers
        items.append(
            Item(
                source=source.name,
                id="arxiv:" + entry.link.split("/abs/")[-1],
                title=clean(entry.title),
                link=entry.link,
                date=published(entry),
                authors=_authors(entry.get("author", "")),
                abstract=clean(entry.get("summary", "").split("Abstract:", 1)[-1]),
            )
        )
    return items


def _authors(text: str) -> list[str]:
    """arXiv puts all names in one field, sometimes with affiliations in brackets."""
    while (shorter := re.sub(r"\([^()]*\)", "", text)) != text:
        text = shorter
    return [clean(name) for name in text.split(",") if name.strip()]
