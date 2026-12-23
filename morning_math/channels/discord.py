"""Discord webhooks: at most 10 embeds and 6,000 characters of embed text in a message."""

import re
from collections.abc import Iterator

from ..models import Item, shorten
from . import body, details, split

MAX_EMBEDS = 10
MAX_CHARS = 5800  # a little under 6,000
MAX_TITLE = 256
MAX_CONTENT = 2000
COLOUR = 0x3B6EA5


def messages(heading: str, items: list[Item], footer: str, limit: int) -> Iterator[tuple[dict, list[Item]]]:
    groups = list(split([(item, _embed(item, limit)) for item in items], _fits)) or [[]]
    for number, group in enumerate(groups, 1):
        lines = [f"**{escape(heading)}**" if number == 1 else "", escape(footer) if number == len(groups) else ""]
        payload = {
            "content": shorten("\n".join(line for line in lines if line), MAX_CONTENT),
            "embeds": [embed for _, embed in group],
            "allowed_mentions": {"parse": []},  # a paper title can never ping anyone
        }
        yield payload, [item for item, _ in group]


def _embed(item: Item, limit: int) -> dict:
    lines = [f"*{escape(details(item))}*"]
    if item.duplicate_of:
        earlier = item.duplicate_of
        lines.append(f"Possible duplicate of [{escape(shorten(earlier['title'], 150))}]({earlier['link']})")
    lines.append(escape(body(item, limit)))
    embed = {"title": _title(item.title), "description": "\n".join(lines), "color": COLOUR}
    if item.link:
        embed["url"] = item.link
    return embed


def _title(title: str) -> str:
    limit = MAX_TITLE
    while len(escaped := escape(shorten(title, limit))) > MAX_TITLE:
        limit -= len(escaped) - MAX_TITLE
    return escaped


def _fits(embeds: list[dict]) -> bool:
    chars = sum(len(embed["title"]) + len(embed["description"]) for embed in embeds)
    return len(embeds) <= MAX_EMBEDS and chars <= MAX_CHARS


def escape(text: str) -> str:
    """Shows markdown characters as they are, so text from a feed cannot format itself or plant links."""
    return re.sub(r"([\\*_~`|>\[\]<])", r"\\\1", text)
