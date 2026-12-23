import json

import httpx
import pytest
from conftest import paper

from morning_math.config import LLMConfig
from morning_math.deep import check_downloadable, extract, locate
from morning_math.http import RequestFailed
from morning_math.llm import LLM

URL = "http://localhost:11434/api/chat"


@pytest.fixture
def ollama(web, monkeypatch):
    monkeypatch.delenv("OLLAMA_URL", raising=False)
    return LLM(LLMConfig("ollama", "some-model"), web.http)


def test_summary_and_score(web, ollama):
    web.pages[URL] = {"message": {"content": json.dumps({"summary": "New.", "score": 14})}}
    assert ollama.summarise(paper(), "lattices") == {"summary": "New.", "score": 10}
    [request] = web.posted
    assert request["model"] == "some-model" and request["format"]["required"] == ["summary", "score"]


def test_no_score_without_an_interest_line(web, ollama):
    web.pages[URL] = {"message": {"content": '{"summary": "New."}'}}
    assert ollama.summarise(paper(), None) == {"summary": "New."}


@pytest.mark.parametrize("answer", ["not json", '{"summary": 3}', "{}"])
def test_a_bad_answer_counts_as_none(web, ollama, answer):
    web.pages[URL] = {"message": {"content": answer}}
    assert ollama.summarise(paper(), None) is None


def test_it_gives_up_after_two_failures(web, ollama):
    web.pages[URL] = httpx.Response(404)
    for _ in range(5):
        assert ollama.summarise(paper(), None) is None
    assert len(web.posted) == 2


def test_anthropic_without_a_key_falls_back(web, monkeypatch, tmp_path):
    for name in ("ANTHROPIC_API_KEY", "ANTHROPIC_AUTH_TOKEN", "ANTHROPIC_PROFILE"):
        monkeypatch.delenv(name, raising=False)
    monkeypatch.setenv("HOME", str(tmp_path))
    assert LLM(LLMConfig("anthropic", "claude-opus-5-5"), web.http).summarise(paper(), None) is None


@pytest.mark.parametrize(
    ("link", "pdf"),
    [
        ("https://arxiv.org/abs/2612.35536v1?context=cs", "https://arxiv.org/pdf/2612.35536"),
        ("https://arxiv.org/abs/quant-ph/9508027", "https://arxiv.org/pdf/quant-ph/9508027"),
        ("https://hexagonmath.org/2612.06618v1", "https://hexagonmath.org/pdf/2612.06618"),
    ],
)
def test_deep_read_links(link, pdf):
    assert locate(link)[2] == pdf


@pytest.mark.parametrize(
    "link", ["https://evil.test/2026/3553", "https://eprint.iacr.org.evil.test/2026/1", "file:///etc/passwd", "2612.1"]
)
def test_deep_read_refuses_other_links(link):
    with pytest.raises(RequestFailed):
        locate(link)


def test_eprint_papers_need_a_saved_pdf():
    site, page, pdf = locate("https://eprint.iacr.org/2026/3553.pdf")
    assert (site, page) == ("eprint", "https://eprint.iacr.org/2026/3553")
    with pytest.raises(RequestFailed, match="--pdf"):
        check_downloadable(pdf)


def test_a_broken_pdf_is_reported():
    with pytest.raises(RequestFailed):
        extract(b"<html>not a pdf</html>", None)
