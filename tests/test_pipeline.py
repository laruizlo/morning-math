import json
from datetime import timedelta

import httpx
import pytest
from conftest import NOW, WEBHOOK, paper

from morning_math import pipeline, sources
from morning_math.models import Item
from morning_math.state import State


@pytest.fixture
def world(web, make_config, monkeypatch, tmp_path):
    """A source whose items a test can set, and a Discord channel that accepts posts."""

    class World:
        def __init__(self):
            self.items = []
            self.config = make_config()
            self.path = tmp_path / "state.json"
            self.llm = None

        def fetch(self, source, since, http):
            if isinstance(self.items, Exception):
                raise self.items
            return [Item(**item.to_dict()) for item in self.items]

        def run(self, now=NOW, force=False):
            state = State.load(self.path)
            pipeline.collect(self.config, state, web.http, self.llm, now)
            state.save()
            before = len(web.posted)
            ok = pipeline.deliver(self.config, state, web.http, self.llm, now, force)
            return ok, web.posted[before:]

    world = World()
    fake = type("Fake", (), {"fetch": staticmethod(world.fetch)})
    monkeypatch.setattr(sources, "modules", lambda: {"iacr-eprint": fake, "arxiv": fake})
    monkeypatch.setenv("TEST_WEBHOOK", WEBHOOK)
    web.pages[WEBHOOK] = {"id": "1"}
    return world


def titles(messages):
    return [embed["title"] for message in messages for embed in message["embeds"]]


def test_first_run_posts_the_five_newest_and_a_second_posts_nothing(world):
    world.items = [paper(n) for n in range(1, 21)]
    ok, messages = world.run()
    assert ok and titles(messages) == [f"Paper number {n}" for n in (20, 19, 18, 17, 16)]
    assert world.run(force=True) == (True, [])


def test_new_items_wait_for_the_schedule(world):
    world.run()
    world.items = [paper(1)]
    assert world.run(NOW + timedelta(hours=6)) == (True, [])  # 18:47, already sent today
    ok, messages = world.run(NOW + timedelta(hours=18))  # 06:47 the next day
    assert titles(messages) == ["Paper number 1"]


def test_an_item_still_listed_after_a_month_is_not_sent_again(world):
    world.items = [paper(1)]
    world.run()
    for day in range(1, 60):
        assert world.run(NOW + timedelta(days=day)) == (True, [])


def test_items_are_forgotten_a_month_after_they_leave_the_feed(world):
    world.items = [paper(1)]
    world.run()
    world.items = []
    world.run(NOW + timedelta(days=29))
    assert State.load(world.path).seen
    world.run(NOW + timedelta(days=31))
    assert not State.load(world.path).seen


def test_the_same_paper_from_another_site_is_dropped_and_a_near_miss_is_marked(world):
    world.items = [paper(1, title="Faster Attacks on Module Lattices", authors=["Ada"])]
    world.run()
    world.items = [
        paper(id="arxiv:1", title="Faster attacks on module lattices", authors=["Ada"]),
        paper(id="arxiv:2", title="Fast Attacks on Module Lattices", authors=["Ada"]),
    ]
    _, messages = world.run(force=True)
    assert titles(messages) == ["Fast Attacks on Module Lattices"]
    assert "Possible duplicate of" in messages[0]["embeds"][0]["description"]


def test_a_failing_source_is_named_and_does_not_stop_the_others(world, make_config, monkeypatch):
    world.config = make_config(sources=[
        {"name": "broken", "type": "arxiv", "categories": ["cs.CR"], "channel": "papers"},
        {"name": "eprint", "type": "iacr-eprint", "channel": "papers"},
    ])
    world.items = [paper(1)]
    modules = sources.modules()
    modules["arxiv"] = type("Bad", (), {"fetch": staticmethod(lambda *a: 1 / 0)})
    monkeypatch.setattr(sources, "modules", lambda: modules)
    ok, messages = world.run()
    assert ok and titles(messages) == ["Paper number 1"]
    assert messages[-1]["content"].endswith("Could not read: broken (unexpected ZeroDivisionError)")


def test_a_failed_post_keeps_the_queue_and_hides_the_webhook(world, web, caplog):
    world.items = [paper(1)]
    web.pages[WEBHOOK] = httpx.Response(500)
    assert world.run()[0] is False
    assert "secret-token" not in caplog.text and "discord.test: HTTP 500" in caplog.text
    assert "secret-token" not in world.path.read_text()
    web.pages[WEBHOOK] = {"id": "1"}
    ok, messages = world.run(NOW + timedelta(hours=6))  # no waiting until tomorrow
    assert ok and titles(messages) == ["Paper number 1"]


def test_only_the_unsent_messages_are_retried(world, web):
    state = State(world.path)
    state.sources["eprint"] = {"last_fetch": NOW.isoformat(), "error": None}
    state.queue["papers"] = [paper(n) for n in range(1, 26)]
    state.save()
    answers = iter([httpx.Response(200), httpx.Response(500)])
    web.pages[WEBHOOK] = lambda request: next(answers)
    assert world.run()[0] is False
    assert len(State.load(world.path).queue["papers"]) == 15
    web.pages[WEBHOOK] = {"id": "1"}
    _, messages = world.run()
    assert len(titles(messages)) == 15


def test_rate_limit_is_waited_out(world, web):
    world.items = [paper(1)]
    answers = iter([httpx.Response(429, headers={"Retry-After": "2.5"}), httpx.Response(200)])
    web.pages[WEBHOOK] = lambda request: next(answers)
    assert world.run()[0] is True
    assert 2.5 in web.sleeps


def test_a_missing_webhook_is_reported_by_name(world, monkeypatch, caplog):
    monkeypatch.delenv("TEST_WEBHOOK")
    world.items = [paper(1)]
    assert world.run()[0] is False
    assert "TEST_WEBHOOK is not set" in caplog.text


class FakeLLM:
    def __init__(self, score=5, same=None):
        self.score, self.same = score, same

    def summarise(self, item, interest):
        return {"summary": f"Summary of {item.title}", "score": self.score(item) if callable(self.score) else self.score}

    def same_paper(self, item, earlier):
        return self.same


def with_filter(make_config, **rules):
    return make_config(sources=[{"name": "eprint", "type": "iacr-eprint", "channel": "papers", "filter": rules}])


def test_scores_order_the_digest_and_hide_only_below_a_minimum(world, make_config):
    world.items = [paper(n) for n in (1, 2, 3)]
    world.llm = FakeLLM(score=lambda item: {"1": 2, "2": 9, "3": 5}[item.id[-1]])
    world.config = with_filter(make_config, interest="lattices")
    _, messages = world.run()
    assert titles(messages) == ["Paper number 2", "Paper number 3", "Paper number 1"]
    assert "Summary of Paper number 2" in messages[0]["embeds"][0]["description"]

    world.path.unlink()
    world.config = with_filter(make_config, interest="lattices", min_score=5)
    assert titles(world.run()[1]) == ["Paper number 2", "Paper number 3"]


@pytest.mark.parametrize(("same", "sent"), [(True, 0), (False, 1)])
def test_the_llm_settles_near_misses(world, same, sent):
    world.items = [paper(1, title="Faster Attacks on Module Lattices", authors=["Ada"])]
    world.run()
    world.llm = FakeLLM(same=same)
    world.items = [paper(2, title="Fast Attacks on Module Lattices", authors=["Ada"])]
    _, messages = world.run(force=True)
    assert len(titles(messages)) == sent
    assert "Possible duplicate" not in json.dumps(messages)
