"""Markdown files for a website: one a day, with the items in the front matter.

The body stays empty, so text from a feed is never read as Markdown or as template code.
"""

import os
from datetime import date

import yaml

from ..config import Channel
from ..models import Item


def write(channel: Channel, items: list[Item], day: date) -> None:
    """Saves the day's file. A second digest on the same day is added to the first."""
    path = channel.path / f"{day.isoformat()}.md"
    entries = yaml.safe_load(path.read_text(encoding="utf-8").split("\n---\n")[0])["items"] if path.exists() else []
    links = {entry["link"] for entry in entries}
    entries += [_entry(channel, item) for item in items if item.link not in links]
    data = {"title": f"Morning Math, {day.day} {day:%B %Y}", "date": day, "items": entries}
    text = yaml.safe_dump(data, allow_unicode=True, sort_keys=False, width=float("inf"))
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name(path.name + ".tmp")
    temporary.write_text(f"---\n{text}---\n", encoding="utf-8")
    os.replace(temporary, path)


def _entry(channel: Channel, item: Item) -> dict:
    entry = {"title": item.title, "link": item.link, "source": item.source, "authors": item.authors}
    if item.abstract and (channel.abstracts is None or item.source in channel.abstracts):
        entry["abstract"] = item.abstract
    for key in ("summary", "score", "duplicate_of"):
        if (value := getattr(item, key)) is not None:
            entry[key] = value
    return entry
