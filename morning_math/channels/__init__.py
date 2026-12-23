"""One module per kind of channel. Except for markdown, which writes files, each has messages(...), which splits a digest to fit.

messages(heading, items, footer, limit) yields (payload, the items in it). `limit` is the
number of characters of summary or abstract to show for each item.
"""

from collections.abc import Callable, Iterator

from ..config import Channel
from ..http import Http
from ..models import Item, shorten

DIGEST_LIMIT = 400
DEEP_LIMIT = 2500


def modules() -> dict:
    from . import discord, slack, teams

    return {"discord": discord, "slack": slack, "teams": teams}


def messages(channel: Channel, heading: str, items: list[Item], footer: str, limit: int = DIGEST_LIMIT) -> Iterator:
    return modules()[channel.type].messages(heading, items, footer, limit)


def send(channel: Channel, url: str, payload: dict, http: Http) -> None:
    """Returns once the service has accepted the message, and raises otherwise."""
    # wait=true makes Discord confirm that the message was stored.
    http.post(url, payload, params={"wait": "true"} if channel.type == "discord" else None)


def details(item: Item) -> str:
    """Who wrote it and where it was found."""
    authors = ", ".join(item.authors[:4]) + (" and others" if len(item.authors) > 4 else "")
    parts = [shorten(authors, 200), item.source, f"relevance {item.score}/10" if item.score is not None else ""]
    return " · ".join(part for part in parts if part)


def body(item: Item, limit: int) -> str:
    return shorten(item.summary or item.abstract, limit)


def split(entries: list[tuple[Item, dict]], fits: Callable[[list[dict]], bool]) -> Iterator[list[tuple[Item, dict]]]:
    """Groups rendered items into as few messages as `fits` allows."""
    group: list[tuple[Item, dict]] = []
    for entry in entries:
        if group and not fits([block for _, block in [*group, entry]]):
            yield group
            group = []
        group.append(entry)
    if group:
        yield group


def as_text(heading: str, items: list[Item], footer: str, limit: int = DIGEST_LIMIT) -> str:
    """The digest as plain text, for --dry-run."""
    parts = [heading]
    for item in items:
        lines = [item.title, details(item), item.link]
        if item.duplicate_of:
            lines.append(f"Possible duplicate of: {item.duplicate_of['title']} {item.duplicate_of['link']}")
        lines.append(body(item, limit))
        parts.append("\n".join(line for line in lines if line))
    return "\n\n".join([*parts, footer] if footer else parts)
