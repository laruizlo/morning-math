"""Microsoft Teams, through a Workflows webhook: an Adaptive Card of at most 28 KB."""

import json
import re
from collections.abc import Iterator

from ..models import Item, shorten
from . import body, details, split

MAX_BYTES = 24000  # leaves room for the heading, the footer and Teams' own wrapping


def messages(heading: str, items: list[Item], footer: str, limit: int) -> Iterator[tuple[dict, list[Item]]]:
    groups = list(split([(item, _container(item, limit)) for item in items], _fits)) or [[]]
    for number, group in enumerate(groups, 1):
        blocks = [block for _, block in group]
        if number == 1:
            blocks.insert(0, _text(escape(heading), size="Large", weight="Bolder"))
        if footer and number == len(groups):
            blocks.append(_text(escape(shorten(footer, 1000)), isSubtle=True, separator=True))
        card = {
            "$schema": "http://adaptivecards.io/schemas/adaptive-card.json",
            "type": "AdaptiveCard",
            "version": "1.4",
            "msteams": {"width": "Full"},
            "body": blocks,
        }
        attachment = {"contentType": "application/vnd.microsoft.card.adaptive", "contentUrl": None, "content": card}
        yield {"type": "message", "attachments": [attachment]}, [item for item, _ in group]


def _container(item: Item, limit: int) -> dict:
    blocks = [_text(_link(shorten(item.title, 300), item.link), weight="Bolder"), _text(escape(details(item)), isSubtle=True)]
    if item.duplicate_of:
        earlier = item.duplicate_of
        blocks.append(_text("Possible duplicate of " + _link(shorten(earlier["title"], 150), earlier["link"])))
    if text := body(item, limit):
        blocks.append(_text(escape(text)))
    return {"type": "Container", "separator": True, "items": blocks}


def _text(text: str, **options) -> dict:
    return {"type": "TextBlock", "text": text, "wrap": True, **options}


def _link(text: str, link: str) -> str:
    return f"[{escape(text)}]({link.replace(')', '%29')})" if link else escape(text)


def _fits(blocks: list[dict]) -> bool:
    return len(json.dumps(blocks)) <= MAX_BYTES


def escape(text: str) -> str:
    return re.sub(r"([\\*_\[\]])", r"\\\1", text)
