"""IACR ePrint, through its RSS feed (https://eprint.iacr.org/rss)."""

from datetime import datetime

from ..config import Source
from ..http import Http
from ..models import Item, clean
from . import published, read_feed

# order=recent sorts by publication date. The default order also lists old papers
# that were revised, which are not new. Holds 100 papers, about four days.
URL = "https://eprint.iacr.org/rss/rss.xml"
ONCE_A_DAY = True  # the archive asks readers to refresh at most once a day


def fetch(source: Source, since: datetime | None, http: Http) -> list[Item]:
    response = http.get(URL, params={"order": "recent"})
    return [
        Item(
            source=source.name,
            id="eprint:" + entry.link.split("eprint.iacr.org/")[-1],
            title=clean(entry.title),
            link=entry.link,
            date=published(entry),
            authors=[clean(author.get("name")) for author in entry.get("authors", [])],
            abstract=clean(entry.get("summary")),
        )
        for entry in read_feed(response.content, "eprint.iacr.org")
    ]
