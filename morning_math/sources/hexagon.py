"""Hexagon (https://hexagonmath.org), through its works API, which lists newest first."""

from datetime import UTC, datetime, timedelta

from ..config import Source
from ..http import Http, RequestFailed
from ..models import Item, clean

URL = "https://hexagonmath.org/api/v1/works"
FIRST_RUN = timedelta(days=2)
OVERLAP = timedelta(hours=6)  # re-read a little, in case a work is listed late
MAX_PAGES = 50


def fetch(source: Source, since: datetime | None, http: Http) -> list[Item]:
    oldest = (since or datetime.now(UTC) - FIRST_RUN) - OVERLAP
    items, params = [], {"limit": 100}
    for _ in range(MAX_PAGES):
        data = http.get(URL, params=params).json()
        for work in data["works"]:
            if datetime.fromisoformat(work["publishedAt"]) < oldest:
                return items
            subjects = [work["subject"], *work["crossListSubjects"]]
            if any(_in_feed(subject, feed) for subject in subjects for feed in source.options["feeds"]):
                items.append(_item(source, work))
        if not data["page"]["has_more"]:
            return items
        params["cursor"] = data["page"]["next_cursor"]
    raise RequestFailed("hexagonmath.org: too many new works to read in one run")


def _in_feed(subject: str, feed: str) -> bool:
    """Feeds are named as on https://hexagonmath.org/feeds: all, a group, or one subject."""
    if feed == "physics":
        return not subject.startswith(("math.", "cs.", "stat."))
    return feed in ("all", subject) or subject.startswith(feed + ".")


def _item(source: Source, work: dict) -> Item:
    return Item(
        source=source.name,
        id="hexagon:" + work["identifier"],
        title=clean(work["title"]),
        link="https://hexagonmath.org/abs/" + work["identifier"],
        date=datetime.fromisoformat(work["publishedAt"]).isoformat(),
        authors=[clean(author["name"]) for author in work["authors"]],
        abstract=clean(work["abstract"]),
    )
