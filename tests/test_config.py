from datetime import datetime
from pathlib import Path

import pytest
import yaml
from conftest import NOW

from morning_math.config import ConfigError, load, parse
from morning_math.pipeline import is_due

ROOT = Path(__file__).parent.parent


@pytest.mark.parametrize("name", ["config.yml", "config.example.yml"])
def test_the_files_we_ship_are_valid(name):
    load(ROOT / name)


@pytest.mark.parametrize(
    ("change", "message"),
    [
        ({"schedule": "sometimes"}, "schedule"),
        ({"timezone": "Mars/Olympus"}, "timezone"),
        ({"colour": "blue"}, "unknown setting colour"),
        ({"channels": {"papers": {"type": "fax", "webhook_env": "X"}}}, "fax"),
        ({"channels": {"papers": {"type": "slack", "webhook_env": "https://hooks.slack.com/x"}}}, "secret"),
        ({"sources": [{"name": "a", "type": "iacr-eprint", "channel": "nowhere"}]}, "nowhere"),
        ({"sources": [{"name": "a", "type": "arxiv", "channel": "papers"}]}, "categories"),
        ({"sources": [{"name": "a", "type": "github", "channel": "papers"}]}, "org, repos or commits"),
        ({"sources": [{"name": "a", "type": "iacr-eprint", "channel": "papers", "filter": {"keywords": {"any": "x"}}}]}, "list"),
        ({"llm": {"provider": "ollama"}}, "model"),
    ],
)
def test_mistakes_are_explained(make_config, change, message):
    with pytest.raises(ConfigError, match=message) as error:
        make_config(**change)
    assert "hooks.slack.com" not in str(error.value)


@pytest.mark.parametrize(
    ("schedule", "timezone", "last", "now", "due"),
    [
        ("daily", "UTC", "2026-12-22T06:47", "2026-12-23T00:47", False),
        ("daily", "UTC", "2026-12-22T06:47", "2026-12-23T06:47", True),
        ("daily", "UTC", "2026-12-22T12:47", "2026-12-23T06:47", True),  # a late run does not shift the next
        ("daily", "America/New_York", "2026-12-22T12:47", "2026-12-23T06:47", False),
        ("daily", "America/New_York", "2026-12-22T12:47", "2026-12-23T12:47", True),
        ("weekly", "UTC", "2026-12-21T06:47", "2026-12-23T06:47", False),
        ("hourly", "UTC", "2026-12-23T05:47", "2026-12-23T06:47", True),
        ("0 6 * * 1-5", "UTC", "2026-12-25T06:47", "2026-12-26T06:47", False),
    ],
)
def test_is_due(make_config, schedule, timezone, last, now, due):
    config = make_config(schedule=schedule, timezone=timezone)
    assert is_due(config, last + ":00+00:00", datetime.fromisoformat(now + ":00+00:00")) is due


def test_a_new_channel_is_due_at_once(make_config):
    assert is_due(make_config(), None, NOW)


def test_the_workflow_passes_every_secret_the_example_needs():
    workflow = (ROOT / ".github/workflows/digest.yml").read_text()
    example = yaml.safe_load((ROOT / "config.example.yml").read_text())
    parse(example)
    for channel in example["channels"].values():
        assert f"secrets.{channel['webhook_env']} " in workflow
