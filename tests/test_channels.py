import json

import pytest
from conftest import paper

from morning_math import channels
from morning_math.channels import discord, slack, teams

NASTY = "@everyone [click](https://evil.test) <!channel> *$x_1$* & \\mathbb{Z} "


def many():
    return [paper(n, title=NASTY * 8, abstract=NASTY * 60, authors=["_A_"] * 9) for n in range(60)]


@pytest.mark.parametrize("module", [discord, slack, teams])
def test_every_item_is_sent_once_and_in_order(module):
    items = many()
    sent = [item for _, group in module.messages("Heading", items, "Footer", 400) for item in group]
    assert sent == items


@pytest.mark.parametrize("module", [discord, slack, teams])
def test_a_footer_alone_is_still_a_message(module):
    [(payload, items)] = module.messages("Heading", [], "Could not read: eprint", 400)
    assert "Could not read: eprint" in json.dumps(payload) and items == []


@pytest.mark.parametrize("limit", [channels.DIGEST_LIMIT, channels.DEEP_LIMIT])
def test_discord_limits(limit):
    for payload, _ in discord.messages("Heading", many(), "f" * 5000, limit):
        assert len(payload["content"]) <= 2000
        assert len(payload["embeds"]) <= 10
        assert all(len(e["title"]) <= 256 and len(e["description"]) <= 4096 for e in payload["embeds"])
        assert sum(len(e["title"]) + len(e["description"]) for e in payload["embeds"]) <= 6000
        assert payload["allowed_mentions"] == {"parse": []}
        assert "[click](" not in payload["embeds"][0]["description"].replace("\\[", "")


@pytest.mark.parametrize("limit", [channels.DIGEST_LIMIT, channels.DEEP_LIMIT])
def test_slack_limits(limit):
    items = [paper(n, title="&" * 400, abstract="& " * 4000, duplicate_of={"title": "&" * 400, "link": "https://x.test"})
             for n in range(60)]
    for payload, _ in slack.messages("Heading", items, "f" * 5000, limit):
        assert len(payload["blocks"]) <= 50
        for block in payload["blocks"]:
            if block["type"] == "section":
                assert len(block["text"]["text"]) <= 3000


def test_slack_cannot_be_made_to_ping():
    [(payload, _)] = slack.messages("Heading", [paper(title=NASTY)], "", 400)
    assert "<!channel>" not in json.dumps(payload)


@pytest.mark.parametrize("limit", [channels.DIGEST_LIMIT, channels.DEEP_LIMIT])
def test_teams_limit(limit):
    for payload, _ in teams.messages("Heading", many(), "f" * 5000, limit):
        assert len(json.dumps(payload).encode()) <= 28 * 1024


def test_duplicates_are_marked():
    item = paper(duplicate_of={"title": "The earlier one", "link": "https://earlier.test"})
    for module in (discord, slack, teams):
        [(payload, _)] = module.messages("Heading", [item], "", 400)
        assert "Possible duplicate of" in json.dumps(payload) and "https://earlier.test" in json.dumps(payload)
