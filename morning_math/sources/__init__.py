"""One module per kind of source. Each has fetch(source, since, http) returning Items.

`since` is the time of the last successful fetch, or None on the first run.
"""

from datetime import UTC, datetime

import feedparser

from ..http import RequestFailed


def read_feed(content: bytes, host: str) -> list:
    # Sanitising is off because it would treat "a<b" in an abstract as an HTML tag.
    feed = feedparser.parse(content, sanitize_html=False, resolve_relative_uris=False)
    if not feed.version or (feed.bozo and not feed.entries):
        raise RequestFailed(f"{host}: the feed could not be read")
    return feed.entries


def published(entry) -> str:
    if parsed := entry.get("published_parsed"):
        return datetime(*parsed[:6], tzinfo=UTC).isoformat()
    return datetime.now(UTC).isoformat()


def modules() -> dict:
    from . import arxiv, eprint, github, hexagon, mail

    return {"iacr-eprint": eprint, "arxiv": arxiv, "hexagon": hexagon, "github": github, "mail": mail}
