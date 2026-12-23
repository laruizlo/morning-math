import json
from datetime import UTC, datetime
from pathlib import Path

import httpx
import pytest

from morning_math import config
from morning_math.http import Http
from morning_math.models import Item

SAMPLES = Path(__file__).parent / "samples"
NOW = datetime(2026, 12, 23, 12, 47, tzinfo=UTC)
WEBHOOK = "https://discord.test/api/webhooks/1/secret-token"


class Web:
    """Stands in for the internet: canned pages by URL prefix, and a record of requests."""

    def __init__(self):
        self.pages = {}
        self.requests = []
        self.sleeps = []
        self.http = Http(httpx.Client(transport=httpx.MockTransport(self._answer)), sleep=self.sleeps.append)

    def _answer(self, request: httpx.Request) -> httpx.Response:
        self.requests.append(request)
        for prefix, page in self.pages.items():
            if str(request.url).startswith(prefix):
                page = page(request) if callable(page) else page
                if isinstance(page, httpx.Response):
                    return page
                return httpx.Response(200, content=page) if isinstance(page, bytes) else httpx.Response(200, json=page)
        return httpx.Response(404)

    @property
    def posted(self) -> list[dict]:
        return [json.loads(request.content) for request in self.requests if request.method == "POST"]


@pytest.fixture
def web():
    return Web()


@pytest.fixture
def make_config():
    def make(**changes):
        data = {
            "channels": {"papers": {"type": "discord", "webhook_env": "TEST_WEBHOOK"}},
            "sources": [{"name": "eprint", "type": "iacr-eprint", "channel": "papers"}],
        }
        return config.parse(data | changes)

    return make


def paper(number: int = 1, **changes) -> Item:
    fields = {
        "source": "eprint",
        "id": f"eprint:2026/{number}",
        "title": f"Paper number {number}",
        "link": f"https://eprint.iacr.org/2026/{number}",
        "date": f"2026-12-{number % 28 + 1:02}T00:00:00+00:00",
        "authors": [f"Author {number}"],
        "abstract": "About lattices.",
    }
    return Item(**(fields | changes))
