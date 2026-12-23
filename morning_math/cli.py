"""The morning-math command."""

import argparse
import logging
import sys
from pathlib import Path

from . import channels, pipeline
from .config import Channel, Config, ConfigError, load
from .deep import check_downloadable, deep_read, locate
from .http import Http, RequestFailed
from .llm import LLM
from .state import State


def main() -> None:
    parser = argparse.ArgumentParser(prog="morning-math", description="A digest of new papers and code.")
    commands = parser.add_subparsers(dest="command", required=True)

    run = commands.add_parser("run", help="fetch new items, and send the digest if it is due")
    run.add_argument("--state", type=Path, default=Path("state.json"), help="where to remember sent items")
    run.add_argument("--now", action="store_true", help="send the digest even if it is not due")

    deep = commands.add_parser("deep", help="summarise one full paper")
    deep.add_argument("link", help="a paper on arXiv, Hexagon or ePrint")
    deep.add_argument("--pdf", type=Path, help="a copy you saved, which ePrint papers need")
    deep.add_argument("--channel", help="where to send it (default: where that site's papers go)")

    for command in (run, deep):
        command.add_argument("--config", type=Path, default=Path("config.yml"))
        command.add_argument("--dry-run", action="store_true", help="print instead of posting, and save nothing")

    args = parser.parse_args()
    logging.basicConfig(level=logging.WARNING, format="%(message)s", stream=sys.stderr)
    logging.getLogger("morning_math").setLevel(logging.INFO)
    try:
        config = load(args.config)
        ok = run_digest(config, args) if args.command == "run" else run_deep(config, args)
    except (ConfigError, RequestFailed, ValueError, OSError) as error:
        sys.exit(f"morning-math: {error}")
    sys.exit(0 if ok else 1)


def run_digest(config: Config, args: argparse.Namespace) -> bool:
    http, now = Http(), pipeline.utc_now()
    llm = LLM(config.llm, http) if config.llm else None
    state = State.load(args.state)
    if args.dry_run:
        state.path = None  # nothing is saved from here on
    pipeline.collect(config, state, http, llm, now, everything=args.dry_run)
    state.save()
    if not args.dry_run:
        return pipeline.deliver(config, state, http, llm, now, force=args.now)
    for channel in config.channels.values():
        items = pipeline.prepare(config, state, channel, llm)
        footer = pipeline.failures(config, state, channel)
        print(f"--- {channel.name} ({channel.type}) ---")
        print(channels.as_text(pipeline.heading(config, items, now), items, footer), end="\n\n")
    return True


def run_deep(config: Config, args: argparse.Namespace) -> bool:
    if not config.llm:
        raise ConfigError("a deep read needs an llm block in the config")
    site, _, pdf = locate(args.link)
    if not args.pdf:
        check_downloadable(pdf)
    channel = _deep_channel(config, args.channel, site)
    if channel.type == "markdown":
        raise ConfigError(f"a deep read can't go to {channel.name}, because it is a markdown channel. Choose another with --channel")
    http = Http()
    if not args.dry_run:
        pipeline.webhook(channel)  # a missing webhook should fail before the LLM is paid for
    item = deep_read(args.link, args.pdf.read_bytes() if args.pdf else None, http, LLM(config.llm, http))
    if args.dry_run:
        print(channels.as_text("Deep read", [item], "", channels.DEEP_LIMIT))
        return True
    for payload, _ in channels.messages(channel, "Deep read", [item], "", channels.DEEP_LIMIT):
        channels.send(channel, pipeline.webhook(channel), payload, http)
    return True


def _deep_channel(config: Config, name: str | None, site: str) -> Channel:
    if name:
        if name not in config.channels:
            raise ConfigError(f"there is no channel named {name}")
        return config.channels[name]
    for source in config.sources:
        if source.type.removeprefix("iacr-") == site:
            return config.channels[source.channel]
    return next(iter(config.channels.values()))
