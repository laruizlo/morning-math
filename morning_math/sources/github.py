"""New repos and releases of an organisation or of named repos, and commits of named repos."""

import os
from datetime import UTC, datetime, timedelta

from ..config import Source
from ..http import Http
from ..models import Item, clean

API = "https://api.github.com"
FIRST_RUN = timedelta(days=7)
OVERLAP = timedelta(days=1)


def fetch(source: Source, since: datetime | None, http: Http) -> list[Item]:
    oldest = (since or datetime.now(UTC) - FIRST_RUN) - OVERLAP
    options, items = source.options, []
    release_repos = list(options.get("repos", []))

    if org := options.get("org"):
        # /users works for organisations too.
        for repo in _newest(http, f"/users/{org}/repos", "created_at", oldest, sort="created"):
            items.append(
                _item(source, f"repo:{repo['id']}", f"New repo: {repo['full_name']}", repo["html_url"],
                      repo["created_at"], repo["description"])
            )
        pushed = _newest(http, f"/users/{org}/repos", "pushed_at", oldest, sort="pushed")
        release_repos += [repo["full_name"] for repo in pushed]

    for name in dict.fromkeys(release_repos):
        for release in _get(http, f"/repos/{name}/releases", per_page=30):
            if release["published_at"] and _time(release["published_at"]) >= oldest:
                title = f"{name} {release['tag_name']}"
                if release["name"] and release["name"] != release["tag_name"]:
                    title += f": {release['name']}"
                items.append(
                    _item(source, f"release:{release['id']}", title, release["html_url"],
                          release["published_at"], release["body"])
                )

    for name in options.get("commits", []):
        for commit in _get(http, f"/repos/{name}/commits", since=oldest.strftime("%Y-%m-%dT%H:%M:%SZ"), per_page=100):
            subject, _, body = commit["commit"]["message"].partition("\n")
            item = _item(source, f"commit:{commit['sha']}", f"{name}: {subject}", commit["html_url"],
                         commit["commit"]["committer"]["date"], body)
            item.authors = [commit["commit"]["author"]["name"]]
            items.append(item)
    return items


def _newest(http: Http, path: str, key: str, oldest: datetime, **params) -> list[dict]:
    """Pages through a newest-first list until it reaches `oldest`."""
    found, page = [], 1
    while True:
        batch = _get(http, path, direction="desc", per_page=100, page=page, **params)
        recent = [entry for entry in batch if entry[key] and _time(entry[key]) >= oldest]
        found += recent
        if len(recent) < 100:
            return found
        page += 1


def _get(http: Http, path: str, **params) -> list[dict]:
    headers = {"Accept": "application/vnd.github+json"}
    if token := os.environ.get("GITHUB_TOKEN"):
        headers["Authorization"] = f"Bearer {token}"
    return http.get(API + path, params=params, headers=headers).json()


def _item(source: Source, id: str, title: str, link: str, date: str, text: str | None) -> Item:
    return Item(
        source=source.name,
        id=f"github:{id}",
        title=clean(title),
        link=link,
        date=_time(date).isoformat(),
        abstract=clean(text),
        is_paper=False,
    )


def _time(text: str) -> datetime:
    return datetime.fromisoformat(text)
