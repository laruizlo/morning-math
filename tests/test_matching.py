import pytest
from conftest import paper

from morning_math.config import Filter
from morning_math.dedup import find_earlier
from morning_math.filters import matches
from morning_math.models import clean


@pytest.mark.parametrize(
    ("keyword", "text", "expected"),
    [
        ("lattice", "Attacks on Lattices", True),
        ("isogeny", "Computing isogenies", True),
        ("FHE", "fast fhe", True),
        ("FHE", "The FHEW scheme", False),
        ("cryptanaly*", "a cryptanalytic attack", True),
        ("zero knowledge", "Zero-Knowledge proofs", True),
        ("quantum algorithm", "new quantum algorithms", True),
        ("C++", "written in C++ and Rust", True),
    ],
)
def test_keywords(keyword, text, expected):
    assert matches(Filter(any=[keyword]), paper(title=text, abstract="")) is expected


def test_any_all_none():
    item = paper(title="A survey of lattice attacks", abstract="")
    assert matches(Filter(), item)
    assert matches(Filter(any=["lattice", "isogeny"], all=["attack"]), item)
    assert not matches(Filter(all=["lattice", "isogeny"]), item)
    assert not matches(Filter(any=["lattice"], none=["survey"]), item)


def test_a_listed_author_gets_a_paper_in_without_a_keyword():
    item = paper(title="A survey of cooking", authors=["Someone Else", "Håkan B. Müller"])
    assert matches(Filter(any=["lattice"], none=["survey"], authors=["Hakan Muller"]), item)
    assert not matches(Filter(authors=["Ada Lovelace"]), item)


def seen(item):
    return {item.id: {"title": item.title, "authors": item.authors, "link": item.link, "is_paper": item.is_paper}}


def test_same_paper_on_another_site():
    earlier = seen(paper(title="Semi-Free-Start Collisions on SHA-256", authors=["José García", "B"]))
    copy = paper(id="arxiv:1", title="Semi Free Start collisions on SHA-256.", authors=["Jose Garcia"])
    assert find_earlier(copy, earlier)[0] == "same"


def test_near_miss_needs_the_same_first_author():
    earlier = seen(paper(title="Faster Attacks on Module Lattices", authors=["Ada"]))
    assert find_earlier(paper(title="Fast Attacks on Module Lattices", authors=["Ada"]), earlier)[0] == "near"
    assert find_earlier(paper(title="Faster Attacks on Module Lattices", authors=["Bob"]), earlier) is None
    assert find_earlier(paper(title="Cooking with Gas", authors=["Ada"]), earlier) is None


def test_releases_are_never_matched_by_title():
    earlier = seen(paper(title="v1.0", is_paper=False))
    assert find_earlier(paper(2, title="v1.0", authors=["Author 1"], is_paper=False), earlier) is None


def test_clean_keeps_mathematics():
    assert clean("<p>If a&lt;b and\n c>d, then <i>x</i></p>") == "If a<b and c>d, then x"
