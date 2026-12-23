"""What must survive between runs: seen items, the unsent queue and run times."""

import json
import os
from datetime import datetime, timedelta
from pathlib import Path

from .models import Item

VERSION = 1


class State:
    def __init__(self, path: Path | None = None):
        self.path = path
        self.seen: dict[str, dict] = {}
        self.queue: dict[str, list[Item]] = {}
        self.sources: dict[str, dict] = {}  # name -> {"last_fetch", "error"}
        self.last_digest: dict[str, str] = {}  # channel -> time

    @classmethod
    def load(cls, path: Path) -> "State":
        state = cls(path)
        if path.exists():
            data = json.loads(path.read_text(encoding="utf-8"))
            if data["version"] != VERSION:
                raise ValueError(f"{path} was written by a different version of Morning Math")
            state.seen = data["seen"]
            state.queue = {name: [Item(**item) for item in items] for name, items in data["queue"].items()}
            state.sources = data["sources"]
            state.last_digest = data["last_digest"]
        return state

    def save(self) -> None:
        """Writes the file in one step, so a crash never leaves half of it. No path means a dry run."""
        if self.path is None:
            return
        data = {
            "version": VERSION,
            "last_digest": self.last_digest,
            "sources": self.sources,
            "queue": {name: [item.to_dict() for item in items] for name, items in self.queue.items()},
            "seen": self.seen,
        }
        self.path.parent.mkdir(parents=True, exist_ok=True)
        temporary = self.path.with_name(self.path.name + ".tmp")
        temporary.write_text(json.dumps(data, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
        os.replace(temporary, self.path)

    def remember(self, item: Item, now: datetime) -> None:
        self.seen[item.id] = {
            "title": item.title,
            "authors": item.authors[:1],
            "link": item.link,
            "is_paper": item.is_paper,
            "last_seen": now.isoformat(),
        }

    def forget_old(self, now: datetime, keep_days: int) -> None:
        """The days count from when an item was last in a feed, so a listed item is never sent again."""
        limit = now - timedelta(days=keep_days)
        self.seen = {
            id: entry for id, entry in self.seen.items() if datetime.fromisoformat(entry["last_seen"]) >= limit
        }
