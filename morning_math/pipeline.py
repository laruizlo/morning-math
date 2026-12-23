"""One run: fetch, filter, drop repeats, queue, then send whatever digest is due."""

import logging
import os
from datetime import UTC, datetime

from croniter import croniter

from . import channels, sources
from .channels import markdown
from .config import Channel, Config, Source
from .dedup import find_earlier
from .filters import matches
from .http import Http, RequestFailed
from .llm import LLM
from .models import Item
from .state import State

log = logging.getLogger(__name__)

FIRST_RUN_ITEMS = 5


def collect(config: Config, state: State, http: Http, llm: LLM | None, now: datetime, everything: bool = False) -> None:
    """Adds new matches to the queue. `everything` also reads sources that were read recently."""
    modules = sources.modules()
    for source in config.sources:
        record = state.sources.setdefault(source.name, {"last_fetch": None, "error": None})
        last_fetch = datetime.fromisoformat(record["last_fetch"]) if record["last_fetch"] else None
        module = modules[source.type]
        if getattr(module, "ONCE_A_DAY", False) and last_fetch and last_fetch.date() == now.date() and not everything:
            continue
        try:
            items = module.fetch(source, last_fetch, http)
        except Exception as error:  # one broken source must not stop the others
            record["error"] = str(error) if isinstance(error, RequestFailed) else f"unexpected {type(error).__name__}"
            log.warning("%s failed: %s", source.name, record["error"], exc_info=not isinstance(error, RequestFailed))
            continue
        added = _add_new(source, items, state, llm, now, first_run=last_fetch is None)
        record.update(last_fetch=now.isoformat(), error=None)
        log.info("%s: %d items read, %d queued", source.name, len(items), added)
    state.forget_old(now, config.keep_days)


def _add_new(source: Source, items: list[Item], state: State, llm: LLM | None, now: datetime, first_run: bool) -> int:
    queue = state.queue.setdefault(source.channel, [])
    added = 0
    for item in sorted(items, key=lambda item: item.date, reverse=True):
        if item.id in state.seen:
            state.seen[item.id]["last_seen"] = now.isoformat()
            continue
        if not matches(source.filter, item):
            continue
        # On its first run a source posts only a few items. The rest count as already seen.
        full = first_run and added >= FIRST_RUN_ITEMS
        found = find_earlier(item, state.seen)
        state.remember(item, now)
        if full or (found and found[0] == "same"):
            continue
        if found:
            same = llm.same_paper(item, found[1]) if llm else None
            if same:
                continue
            if same is None:
                item.duplicate_of = {"title": found[1]["title"], "link": found[1]["link"]}
        queue.append(item)
        added += 1
    return added


def deliver(config: Config, state: State, http: Http, llm: LLM | None, now: datetime, force: bool = False) -> bool:
    """Sends the digests that are due. Returns False if any channel failed; its items stay queued."""
    all_sent = True
    for channel in config.channels.values():
        if not force and not is_due(config, state.last_digest.get(channel.name), now):
            continue
        items = prepare(config, state, channel, llm)
        footer = failures(config, state, channel)
        try:
            if channel.type == "markdown":
                if items:
                    markdown.write(channel, items, now.astimezone(config.timezone).date())
                state.queue[channel.name] = []
            elif items or footer:
                _send(channel, heading(config, items, now), items, footer, state, http)
        except (RequestFailed, OSError) as error:
            log.error("channel %s failed: %s", channel.name, error)
            all_sent = False
            continue
        state.last_digest[channel.name] = now.isoformat()
        state.save()
        log.info("channel %s: %d items sent", channel.name, len(items))
    return all_sent


def prepare(config: Config, state: State, channel: Channel, llm: LLM | None) -> list[Item]:
    """Adds summaries and scores, applies any minimum score, and puts the best matches first."""
    filters = {source.name: source.filter for source in config.sources}
    kept = []
    for item in state.queue.get(channel.name, []):
        rules = filters.get(item.source)  # None if the source has since left the config
        if llm and item.summary is None and (answer := llm.summarise(item, rules.interest if rules else None)):
            item.summary, item.score = answer["summary"], answer.get("score")
        if rules and rules.min_score is not None and item.score is not None and item.score < rules.min_score:
            continue
        kept.append(item)
    kept.sort(key=lambda item: -1 if item.score is None else item.score, reverse=True)
    state.queue[channel.name] = kept
    state.save()
    return list(kept)


def _send(channel: Channel, title: str, items: list[Item], footer: str, state: State, http: Http) -> None:
    url = webhook(channel)
    for payload, sent in channels.messages(channel, title, items, footer):
        channels.send(channel, url, payload, http)
        # Saving after every message means a crash can repeat at most one of them.
        sent_ids = {item.id for item in sent}
        state.queue[channel.name] = [item for item in state.queue.get(channel.name, []) if item.id not in sent_ids]
        state.save()


def webhook(channel: Channel) -> str:
    if url := os.environ.get(channel.webhook_env, "").strip():
        return url
    raise RequestFailed(f"{channel.webhook_env} is not set")


def failures(config: Config, state: State, channel: Channel) -> str:
    broken = [
        f"{source.name} ({error})"
        for source in config.sources
        if source.channel == channel.name and (error := state.sources.get(source.name, {}).get("error"))
    ]
    return "Could not read: " + ", ".join(broken) if broken else ""


def heading(config: Config, items: list[Item], now: datetime) -> str:
    local = now.astimezone(config.timezone)
    count = f"{len(items)} new item{'' if len(items) == 1 else 's'}" if items else "nothing new"
    return f"Morning Math, {local.day} {local:%B %Y}: {count}"


def is_due(config: Config, last: str | None, now: datetime) -> bool:
    if last is None:
        return True
    local = datetime.fromisoformat(last).astimezone(config.timezone)
    return croniter(config.schedule, local).get_next(datetime) <= now


def utc_now() -> datetime:
    return datetime.now(UTC)
