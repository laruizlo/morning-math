import os
from datetime import timedelta

import httpx
import pytest
from conftest import NOW, SAMPLES

from morning_math.http import RequestFailed
from morning_math.sources import arxiv, eprint, github, hexagon, mail


def test_eprint(web, make_config):
    web.pages["https://eprint.iacr.org/rss/rss.xml"] = (SAMPLES / "eprint.rss").read_bytes()
    items = eprint.fetch(make_config().sources[0], None, web.http)
    assert [item.id for item in items] == ["eprint:2026/3553", "eprint:2026/3552", "eprint:2026/3551"]
    assert items[2].authors == ["Dario Catalano", "Valentina Frasca", "Emanuele Giunta"]
    assert items[2].link == "https://eprint.iacr.org/2026/3551"
    assert items[2].abstract.startswith("Short signatures")
    # The default order would list revised old papers as if they were new.
    assert web.requests[0].url.params["order"] == "recent"


def arxiv_source(make_config):
    return make_config(
        sources=[{"name": "arxiv", "type": "arxiv", "categories": ["cs.CR", "quant-ph"], "channel": "papers"}]
    ).sources[0]


def test_arxiv_keeps_new_and_cross_listed_papers_only(web, make_config):
    web.pages["https://rss.arxiv.org/rss/cs.CR+quant-ph"] = (SAMPLES / "arxiv.rss").read_bytes()
    items = arxiv.fetch(arxiv_source(make_config), None, web.http)
    assert len(items) == 2
    assert items[0].id == "arxiv:2612.35536"
    assert items[0].authors == ["Lei You"]
    assert items[0].abstract.startswith("Experimental design")


def test_arxiv_day_without_announcements_is_not_an_error(web, make_config):
    web.pages["https://rss.arxiv.org/"] = (SAMPLES / "arxiv-empty.rss").read_bytes()
    assert arxiv.fetch(arxiv_source(make_config), None, web.http) == []


def test_arxiv_author_affiliations_are_dropped():
    assert arxiv._authors("Ada Lovelace (London (UK), Analytical Engines), Alan Turing") == ["Ada Lovelace", "Alan Turing"]


def test_a_page_that_is_not_a_feed_is_an_error(web, make_config):
    web.pages["https://rss.arxiv.org/"] = b"<html><body>Down for maintenance</body></html>"
    with pytest.raises(RequestFailed):
        arxiv.fetch(arxiv_source(make_config), None, web.http)


def hexagon_source(make_config, feed):
    return make_config(
        sources=[{"name": "hexagon", "type": "hexagon", "feeds": [feed], "channel": "papers"}]
    ).sources[0]


def test_hexagon(web, make_config):
    import json

    web.pages[hexagon.URL] = json.loads((SAMPLES / "hexagon.json").read_text())
    items = hexagon.fetch(hexagon_source(make_config, "physics"), NOW - timedelta(days=5), web.http)
    assert len(items) == 3
    assert items[0].id == "hexagon:2612.06618"
    assert items[0].link == "https://hexagonmath.org/abs/2612.06618"
    # That work is in math-ph and cross-listed to math.AC.
    assert len(hexagon.fetch(hexagon_source(make_config, "math.AC"), NOW - timedelta(days=5), web.http)) == 1


def test_hexagon_pages_back_to_the_last_fetch(web, make_config):
    def work(number, hours_ago):
        published = (NOW - timedelta(hours=hours_ago)).isoformat().replace("+00:00", "Z")
        return {"identifier": f"2612.{number:05}", "title": "T", "abstract": "A", "subject": "quant-ph",
                "crossListSubjects": [], "authors": [], "publishedAt": published}

    pages = {
        None: {"works": [work(4, 1), work(3, 5)], "page": {"has_more": True, "next_cursor": "two"}},
        "two": {"works": [work(2, 20), work(1, 40)], "page": {"has_more": True, "next_cursor": "three"}},
    }
    web.pages[hexagon.URL] = lambda request: httpx.Response(200, json=pages[request.url.params.get("cursor")])
    items = hexagon.fetch(hexagon_source(make_config, "all"), NOW - timedelta(hours=24), web.http)
    assert [item.id for item in items] == ["hexagon:2612.00004", "hexagon:2612.00003", "hexagon:2612.00002"]


@pytest.mark.parametrize(
    ("subject", "feed", "expected"),
    [("quant-ph", "physics", True), ("math-ph", "math", False), ("math.NT", "math", True),
     ("cs.IT", "physics", False), ("cs.IT", "cs.IT", True), ("stat.TH", "all", True)],
)
def test_hexagon_feed_groups(subject, feed, expected):
    assert hexagon._in_feed(subject, feed) is expected


def test_github(web, make_config, monkeypatch):
    monkeypatch.setenv("GITHUB_TOKEN", "test-token")
    old = "2020-01-01T00:00:00Z"
    recent = "2026-12-23T01:00:00Z"
    repo = {"id": 1, "full_name": "acme/new", "html_url": "https://github.com/acme/new", "description": "Shiny",
            "created_at": recent, "pushed_at": recent}
    quiet = repo | {"id": 2, "full_name": "acme/quiet", "created_at": old, "pushed_at": old}
    release = {"id": 7, "tag_name": "v1", "name": "First", "html_url": "https://github.com/acme/new/releases/v1",
               "published_at": recent, "body": "Notes"}
    commit = {"sha": "abc", "html_url": "https://github.com/acme/named/commit/abc",
              "commit": {"message": "Fix it\n\nProperly", "committer": {"date": recent}, "author": {"name": "Ada"}}}
    api = "https://api.github.com"
    web.pages = {
        f"{api}/users/acme/repos": [repo, quiet],
        f"{api}/repos/acme/new/releases": [release, release | {"id": 6, "published_at": old}, release | {"published_at": None}],
        f"{api}/repos/acme/named/commits": [commit],
    }
    source = make_config(
        sources=[{"name": "gh", "type": "github", "org": "acme", "commits": ["acme/named"], "channel": "papers"}]
    ).sources[0]
    items = github.fetch(source, NOW - timedelta(hours=6), web.http)
    assert [item.title for item in items] == ["New repo: acme/new", "acme/new v1: First", "acme/named: Fix it"]
    assert not any(item.is_paper for item in items)
    assert not any("quiet/releases" in str(request.url) for request in web.requests)
    assert web.requests[0].headers["Authorization"] == "Bearer test-token"


START = b"""\
From: 'Ada Lovelace' via pqc-forum <pqc-forum@list.nist.gov>
Subject: [pqc-forum] A question about ML-KEM
Message-ID: <one@example.com>
Date: Wed, 23 Dec 2026 09:00:00 +0100
List-ID: <pqc-forum.list.nist.gov>
Content-Type: text/plain; charset=utf-8

Why is q = 3329?
> quoted text
To view this discussion visit https://groups.google.com/a/list.nist.gov/d/msgid/pqc-forum/one%40example.com.
"""


def test_mail_gives_one_item_per_new_thread(web, make_config, monkeypatch):
    reply = START.replace(b"<one@", b"<two@").replace(b"Date:", b"In-Reply-To: <one@example.com>\nDate:")
    other_list = START.replace(b"<one@", b"<three@").replace(b"<pqc-forum.list", b"<knitting.list")
    cfrg = (START.replace(b"<one@", b"<four@").replace(b"<pqc-forum.list.nist.gov>", b"<cfrg.irtf.org>")
            .replace(b"Date:", b"Archived-At: <https://mailarchive.ietf.org/arch/msg/cfrg/xyz>\nDate:"))
    monkeypatch.setattr(mail, "_messages", lambda *args: [START, reply, other_list, cfrg])
    monkeypatch.setitem(os.environ, "MAIL_USER", "me")
    monkeypatch.setitem(os.environ, "MAIL_PASSWORD", "test")
    source = make_config(
        sources=[{"name": "lists", "type": "mail", "host": "imap.test", "user_env": "MAIL_USER",
                  "password_env": "MAIL_PASSWORD", "lists": ["pqc-forum", "CFRG"], "channel": "papers"}]
    ).sources[0]
    first, second = mail.fetch(source, None, web.http)
    assert first.title == "A question about ML-KEM"
    assert first.authors == ["Ada Lovelace"]
    assert first.date == "2026-12-23T08:00:00+00:00"
    assert first.link == "https://groups.google.com/a/list.nist.gov/d/msgid/pqc-forum/one%40example.com"
    assert "quoted" not in first.abstract
    assert second.link == "https://mailarchive.ietf.org/arch/msg/cfrg/xyz"
