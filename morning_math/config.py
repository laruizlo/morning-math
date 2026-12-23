"""Reads and checks the YAML config file."""

from dataclasses import dataclass, field
from pathlib import Path
from zoneinfo import ZoneInfo

import yaml
from croniter import croniter

SCHEDULES = {"hourly": "0 * * * *", "daily": "0 6 * * *", "weekly": "0 6 * * 1"}
WEBHOOK_TYPES = ("discord", "slack", "teams")
CHANNEL_TYPES = (*WEBHOOK_TYPES, "markdown")
LLM_PROVIDERS = ("anthropic", "ollama")
# Options per source type: (required, optional), besides name, type, channel and filter.
SOURCE_OPTIONS = {
    "iacr-eprint": ((), ()),
    "arxiv": (("categories",), ()),
    "hexagon": (("feeds",), ()),
    "github": ((), ("org", "repos", "commits")),
    "mail": (("host", "user_env", "password_env", "lists"), ("folder",)),
}
LIST_OPTIONS = ("categories", "feeds", "repos", "commits", "lists")


class ConfigError(Exception):
    pass


@dataclass
class Filter:
    any: list[str] = field(default_factory=list)
    all: list[str] = field(default_factory=list)
    none: list[str] = field(default_factory=list)
    authors: list[str] = field(default_factory=list)
    interest: str | None = None
    min_score: int | None = None


@dataclass
class Source:
    name: str
    type: str
    channel: str
    filter: Filter
    options: dict


@dataclass
class Channel:
    name: str
    type: str
    webhook_env: str = ""
    path: Path | None = None  # markdown: the folder for the files
    abstracts: list[str] | None = None  # markdown: sources to print abstracts from; None means all


@dataclass
class LLMConfig:
    provider: str
    model: str
    url: str = "http://localhost:11434"


@dataclass
class Config:
    schedule: str  # always a cron expression
    timezone: ZoneInfo
    keep_days: int
    channels: dict[str, Channel]
    sources: list[Source]
    llm: LLMConfig | None


def load(path: Path) -> Config:
    try:
        data = yaml.safe_load(path.read_text(encoding="utf-8"))
    except FileNotFoundError:
        raise ConfigError(f"{path} does not exist") from None
    except yaml.YAMLError as error:
        raise ConfigError(f"{path} is not valid YAML: {error}") from None
    return parse(data)


def parse(data: object) -> Config:
    top = _mapping(data, "the config", ("channels", "sources"), ("schedule", "timezone", "llm", "cache"))

    schedule = str(top.get("schedule", "daily"))
    schedule = SCHEDULES.get(schedule, schedule)
    if not croniter.is_valid(schedule):
        raise ConfigError(f"schedule: {schedule!r} is not hourly, daily, weekly or a cron string")
    try:
        timezone = ZoneInfo(str(top.get("timezone", "UTC")))
    except (KeyError, ValueError, OSError):
        raise ConfigError(f"timezone: {top['timezone']!r} is not a known time zone") from None

    cache = _mapping(top.get("cache", {}), "cache", (), ("keep_days",))
    keep_days = cache.get("keep_days", 30)
    if type(keep_days) is not int or keep_days < 1:
        raise ConfigError("cache: keep_days must be a whole number of days, 1 or more")

    channels = {str(name): _channel(str(name), value) for name, value in _mapping(top["channels"], "channels").items()}

    if not isinstance(top["sources"], list) or not top["sources"]:
        raise ConfigError("sources: expected a list with at least one source")
    sources = [_source(value, position, channels) for position, value in enumerate(top["sources"], 1)]
    names = [source.name for source in sources]
    for name in names:
        if names.count(name) > 1:
            raise ConfigError(f"sources: two sources are named {name}")
    for channel in channels.values():
        for name in channel.abstracts or []:
            _one_of(name, tuple(names), f"channel {channel.name}: abstracts")

    return Config(schedule, timezone, keep_days, channels, sources, _llm(top.get("llm")))


def _channel(name: str, value: object) -> Channel:
    where = f"channel {name}"
    if not isinstance(value, dict) or "type" not in value:
        raise ConfigError(f"{where}: type is required")
    _one_of(value["type"], CHANNEL_TYPES, f"{where}: type")
    if value["type"] == "markdown":
        _mapping(value, where, ("type", "path"), ("abstracts",))
        abstracts = _strings(value["abstracts"], f"{where}: abstracts") if "abstracts" in value else None
        return Channel(name, "markdown", path=Path(str(value["path"])), abstracts=abstracts)
    _mapping(value, where, ("type", "webhook_env"))
    if "://" in str(value["webhook_env"]):
        raise ConfigError(
            f"{where}: webhook_env must name an environment variable. The URL itself is a secret and must not be here"
        )
    return Channel(name, value["type"], str(value["webhook_env"]))


def _source(value: object, position: int, channels: dict) -> Source:
    where = f"source {value['name']}" if isinstance(value, dict) and "name" in value else f"source number {position}"
    if not isinstance(value, dict) or not {"name", "type", "channel"} <= value.keys():
        raise ConfigError(f"{where}: name, type and channel are required")
    _one_of(value["type"], tuple(SOURCE_OPTIONS), f"{where}: type")
    required, optional = SOURCE_OPTIONS[value["type"]]
    _mapping(value, where, ("name", "type", "channel", *required), ("filter", *optional))
    _one_of(value["channel"], tuple(channels), f"{where}: channel")
    options = {key: value[key] for key in (*required, *optional) if key in value}
    for key in LIST_OPTIONS:
        if key in options:
            options[key] = _strings(options[key], f"{where}: {key}")
    if value["type"] == "github" and not options:
        raise ConfigError(f"{where}: give at least one of org, repos or commits")
    for repo in options.get("repos", []) + options.get("commits", []):
        if repo.count("/") != 1:
            raise ConfigError(f"{where}: {repo!r} should look like owner/name")
    return Source(str(value["name"]), value["type"], value["channel"], _filter(value.get("filter"), where), options)


def _filter(value: object, where: str) -> Filter:
    value = _mapping(value or {}, f"{where}: filter", (), ("keywords", "authors", "interest", "min_score"))
    keywords = _mapping(value.get("keywords") or {}, f"{where}: keywords", (), ("any", "all", "none"))
    min_score = value.get("min_score")
    if min_score is not None and (type(min_score) is not int or not 0 <= min_score <= 10):
        raise ConfigError(f"{where}: min_score must be a whole number from 0 to 10")
    if min_score is not None and not value.get("interest"):
        raise ConfigError(f"{where}: min_score needs an interest line to score against")
    return Filter(
        **{key: _strings(words, f"{where}: keywords {key}") for key, words in keywords.items()},
        authors=_strings(value.get("authors") or [], f"{where}: authors"),
        interest=value.get("interest"),
        min_score=min_score,
    )


def _llm(value: object) -> LLMConfig | None:
    if value is None:
        return None
    value = _mapping(value, "llm", ("provider",), ("model", "url"))
    _one_of(value["provider"], LLM_PROVIDERS, "llm: provider")
    if value["provider"] == "ollama" and "model" not in value:
        raise ConfigError("llm: name the Ollama model to use, e.g. model: gemma3")
    value.setdefault("model", "claude-opus-5-5")
    return LLMConfig(**{key: str(item) for key, item in value.items()})


def _mapping(value: object, where: str, required: tuple = (), optional: tuple = ()) -> dict:
    if not isinstance(value, dict):
        raise ConfigError(f"{where}: expected settings, found {value!r}")
    if missing := [key for key in required if key not in value]:
        raise ConfigError(f"{where}: missing {', '.join(missing)}")
    if required or optional:
        if unknown := [str(key) for key in value if key not in required + optional]:
            raise ConfigError(f"{where}: unknown setting {', '.join(unknown)}")
    return dict(value)


def _one_of(value: object, choices: tuple, where: str) -> None:
    if value not in choices:
        raise ConfigError(f"{where} is {value!r}, expected one of: {', '.join(choices)}")


def _strings(value: object, where: str) -> list[str]:
    if not isinstance(value, list) or not all(isinstance(item, (str, int, float)) for item in value):
        raise ConfigError(f"{where}: expected a list, e.g. [one, two]")
    return [str(item) for item in value]
