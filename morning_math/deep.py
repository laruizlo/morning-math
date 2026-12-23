"""Summarises one full paper from its PDF."""

import io
import logging
import re

from pypdf import PdfReader
from pypdf.errors import PyPdfError

from .http import Http, RequestFailed
from .llm import LLM
from .models import Item
from .pipeline import utc_now

# Only these sites are read, so a link cannot point the monitor anywhere else.
# ePrint does not let programs download PDFs, so its papers need a copy the user saved.
PAPERS = {
    "eprint": (r"https?://eprint\.iacr\.org/(\d{4}/\d+)(?:\.pdf)?", "https://eprint.iacr.org/{}", None),
    "arxiv": (
        r"https?://(?:www\.)?arxiv\.org/(?:abs|pdf|html)/([\w.-]+/\d{7}|\d{4}\.\d{4,5})(?:v\d+)?(?:\.pdf)?",
        "https://arxiv.org/abs/{}",
        "https://arxiv.org/pdf/{}",
    ),
    "hexagon": (
        r"https?://hexagonmath\.org/(?:(?:abs|pdf)/)?(\d{4}\.\d+)(?:v\d+)?",
        "https://hexagonmath.org/abs/{}",
        "https://hexagonmath.org/pdf/{}",
    ),
}


def deep_read(link: str, saved_pdf: bytes | None, http: Http, llm: LLM) -> Item:
    site, page, pdf = locate(link)
    if saved_pdf is None:
        check_downloadable(pdf)
        saved_pdf = http.get(pdf).content
    text, note = extract(saved_pdf, llm.max_chars)
    answer = llm.read_paper(text)
    if answer is None:
        raise RequestFailed("the LLM could not summarise the paper")
    summary = f"{answer['summary']} Limits: {answer['limits']}"
    return Item(
        source=f"{site}, full paper{note}",
        id=page,
        title=answer["title"],
        link=page,
        date=utc_now().isoformat(),
        summary=summary,
    )


def check_downloadable(pdf: str | None) -> None:
    if pdf is None:
        raise RequestFailed(
            "ePrint does not let programs download PDFs. Save the PDF from your browser and add --pdf FILE"
        )


def locate(link: str) -> tuple[str, str, str | None]:
    """Returns the site, the paper's page, and its PDF where programs may download it."""
    for site, (pattern, page, pdf) in PAPERS.items():
        if found := re.fullmatch(pattern, re.split(r"[?#]", link.strip())[0].rstrip("/")):
            return site, page.format(found[1]), pdf and pdf.format(found[1])
    raise RequestFailed("the link must be to a paper on eprint.iacr.org, arxiv.org or hexagonmath.org")


def extract(content: bytes, max_chars: int | None) -> tuple[str, str]:
    """The paper's text, and a note if only its first pages fit."""
    logging.getLogger("pypdf").setLevel(logging.ERROR)
    try:
        reader = PdfReader(io.BytesIO(content))
        pages = [page.extract_text() for page in reader.pages]
    except (PyPdfError, ValueError, KeyError) as error:
        raise RequestFailed(f"the PDF could not be read ({type(error).__name__})") from None
    if not "".join(pages).strip():
        raise RequestFailed("the PDF holds no text, so it may be a scan")
    text, used = "", 0
    for page in pages:
        if max_chars and used and len(text) + len(page) > max_chars:
            return text, f" (first {used} of {len(pages)} pages)"
        text += page + "\n"
        used += 1
    return text, ""
