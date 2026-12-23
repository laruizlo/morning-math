"""Mailing lists, read from a mailbox that is subscribed to them. One item per new thread."""

import email
import email.policy
import imaplib
import os
import re
from datetime import UTC, datetime, timedelta
from email.message import EmailMessage
from email.utils import parseaddr

from ..config import Source
from ..http import Http, RequestFailed
from ..models import Item, clean

FIRST_RUN = timedelta(days=7)
OVERLAP = timedelta(days=2)  # IMAP searches by whole days, in the server's time zone
MONTHS = "Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec".split()


def fetch(source: Source, since: datetime | None, http: Http) -> list[Item]:
    options = source.options
    user, password = (os.environ.get(options[key]) for key in ("user_env", "password_env"))
    if not user or not password:
        raise RequestFailed(f"{options['user_env']} or {options['password_env']} is not set")
    oldest = (since or datetime.now(UTC) - FIRST_RUN) - OVERLAP
    items = []
    for raw in _messages(options["host"], user, password, options.get("folder", "INBOX"), oldest):
        message = email.message_from_bytes(raw, policy=email.policy.default)
        list_id = str(message.get("List-Id", "")).lower()
        if any(f"<{name.lower()}." in list_id for name in options["lists"]) and _starts_thread(message):
            items.append(_item(source, message))
    return items


def _messages(host: str, user: str, password: str, folder: str, oldest: datetime) -> list[bytes]:
    try:
        with imaplib.IMAP4_SSL(host, timeout=60) as mailbox:
            mailbox.login(user, password)
            status, _ = mailbox.select(f'"{folder}"', readonly=True)
            if status != "OK":
                raise RequestFailed(f"{host}: there is no folder {folder}")
            day = f"{oldest.day:02}-{MONTHS[oldest.month - 1]}-{oldest.year}"
            _, found = mailbox.search(None, "SINCE", day)
            messages = []
            for number in found[0].split():
                _, parts = mailbox.fetch(number.decode(), "(BODY.PEEK[])")
                messages += [part[1] for part in parts if isinstance(part, tuple)]
            return messages
    except (imaplib.IMAP4.error, OSError) as error:
        raise RequestFailed(f"{host}: mailbox could not be read ({type(error).__name__})") from None


def _starts_thread(message: EmailMessage) -> bool:
    is_reply = message.get("In-Reply-To") or message.get("References")
    return bool(message.get("Message-ID")) and not is_reply and not re.match(r"\s*(\[[^]]*\]\s*)*re:", str(message.get("Subject", "")), re.I)


def _item(source: Source, message: EmailMessage) -> Item:
    part = message.get_body(preferencelist=("plain", "html"))
    try:
        body = part.get_content() if part else ""
    except (LookupError, UnicodeError):
        body = ""  # an unknown or wrong character set
    name, address = parseaddr(str(message.get("From", "")))
    name = re.sub(r"\s+via\s+.*$", "", name).strip("'\" ")  # Google Groups: 'Ada Lovelace' via pqc-forum
    date = message["Date"].datetime if message["Date"] and message["Date"].datetime else datetime.now(UTC)
    if date.tzinfo is None:
        date = date.replace(tzinfo=UTC)
    lines = [line for line in body.splitlines() if not line.startswith(">")]
    return Item(
        source=source.name,
        id="mail:" + str(message["Message-ID"]).strip(),
        title=clean(re.sub(r"^\s*(\[[^]]*\]\s*)+", "", str(message.get("Subject", "")))) or "(no subject)",
        link=_link(message, body),
        date=date.astimezone(UTC).isoformat(),
        authors=[clean(name or address.split("@")[0])],
        abstract=clean("\n".join(lines).split("\n-- \n")[0]),
        is_paper=False,
    )


def _link(message: EmailMessage, body: str) -> str:
    """The message in the public archive: IETF lists give a header, Google Groups a line at the end."""
    if found := re.search(r"https://[^\s<>]+", str(message.get("Archived-At", ""))):
        return found[0]
    if found := re.search(r"https://groups\.google\.com/[^\s<>\"]*/d/msgid/[^\s<>\"]+", body):
        return found[0].rstrip(".")
    found = re.search(r"https://[^\s<>]+", str(message.get("List-Archive", "")))
    return found[0] if found else ""
