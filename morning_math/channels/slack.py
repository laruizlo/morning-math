"""Slack webhooks: at most 50 blocks in a message and 3,000 characters in a section."""

from collections.abc import Iterator

from ..models import Item, shorten
from . import body, details, split

MAX_BLOCKS = 45  # leaves room for the heading and footer
MAX_BODY = 2000
MAX_CHARS = 12000  # not a documented limit, but keeps one message readable


def messages(heading: str, items: list[Item], footer: str, limit: int) -> Iterator[tuple[dict, list[Item]]]:
    groups = list(split([(item, _section(_text(item, limit))) for item in items], _fits)) or [[]]
    for number, group in enumerate(groups, 1):
        blocks = [block for _, block in group]
        if number == 1:
            blocks.insert(0, {"type": "header", "text": {"type": "plain_text", "text": shorten(heading, 150)}})
        if footer and number == len(groups):
            blocks.append({"type": "context", "elements": [{"type": "mrkdwn", "text": escape(shorten(footer, 1500))}]})
        # "text" is what the phone notification shows.
        payload = {"text": escape(heading), "blocks": blocks, "unfurl_links": False, "unfurl_media": False}
        yield payload, [item for item, _ in group]


def _text(item: Item, limit: int) -> str:
    title = _link(shorten(item.title, 300), item.link)
    lines = [f"*{title}*", escape(details(item))]
    if item.duplicate_of:
        lines.append("Possible duplicate of " + _link(shorten(item.duplicate_of["title"], 150), item.duplicate_of["link"]))
    lines.append(escape(body(item, min(limit, MAX_BODY))))
    return "\n".join(line for line in lines if line)


def _section(text: str) -> dict:
    return {"type": "section", "text": {"type": "mrkdwn", "text": text[:3000]}}


def _link(text: str, link: str) -> str:
    return f"<{link}|{escape(text).replace('|', '¦')}>" if link else escape(text)


def _fits(blocks: list[dict]) -> bool:
    return len(blocks) <= MAX_BLOCKS and sum(len(block["text"]["text"]) for block in blocks) <= MAX_CHARS


def escape(text: str) -> str:
    """Slack's three special characters. This also disarms mentions such as <!channel>."""
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
