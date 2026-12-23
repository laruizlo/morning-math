from datetime import date, timedelta

import pytest
import yaml
from conftest import NOW, paper

from morning_math import pipeline
from morning_math.config import ConfigError
from morning_math.state import State


def read_front(folder):
    text = (folder / "2026-12-23.md").read_text(encoding="utf-8")
    assert text.startswith("---\n") and text.endswith("\n---\n")
    return yaml.safe_load(text.split("\n---\n")[0])


@pytest.fixture
def send(make_config, web, tmp_path):
    config = make_config(
        channels={"site": {"type": "markdown", "path": str(tmp_path / "news"), "abstracts": ["arXiv"]}},
        sources=[
            {"name": "eprint", "type": "iacr-eprint", "channel": "site"},
            {"name": "arXiv", "type": "arxiv", "categories": ["cs.CR"], "channel": "site"},
        ],
    )
    state = State(tmp_path / "state.json")

    def send(*items, now=NOW):
        state.queue["site"] = list(items)
        assert pipeline.deliver(config, state, web.http, None, now, force=True)
        assert state.queue["site"] == [] and not web.requests
        return tmp_path / "news"

    return send


def test_a_digest_becomes_a_dated_file(send):
    title = "Key: {{ x }} --- $O(2^{n})$ <b> # ü"
    folder = send(paper(1, title=title), paper(2, source="arXiv", link="https://arxiv.org/abs/2"))
    data = read_front(folder)
    assert data["date"] == date(2026, 12, 23) and data["title"] == "Morning Math, 23 December 2026"
    first, second = data["items"]
    assert first == {"title": title, "link": "https://eprint.iacr.org/2026/1", "source": "eprint", "authors": ["Author 1"]}
    assert second["abstract"] == "About lattices."


def test_a_second_digest_on_the_same_day_adds_to_the_file(send):
    send(paper(1))
    folder = send(paper(1), paper(2), now=NOW + timedelta(hours=1))
    assert [item["title"] for item in read_front(folder)["items"]] == ["Paper number 1", "Paper number 2"]


def test_a_day_without_items_has_no_file(send):
    assert not send().exists()


@pytest.mark.parametrize(
    ("channel", "message"),
    [
        ({"type": "markdown"}, "missing path"),
        ({"type": "markdown", "path": "news", "webhook_env": "X"}, "unknown setting webhook_env"),
        ({"type": "markdown", "path": "news", "abstracts": ["nowhere"]}, "nowhere"),
        ({"type": "slack"}, "missing webhook_env"),
        ({"type": "slack", "webhook_env": "X", "path": "news"}, "unknown setting path"),
    ],
)
def test_channel_mistakes_are_explained(make_config, channel, message):
    with pytest.raises(ConfigError, match=message):
        make_config(channels={"papers": channel})
