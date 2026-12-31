# Morning Math

Morning Math watches research and code sources, and posts one digest a day of the new items that match your filters to Discord, Slack or Microsoft Teams. You run your own copy, for example on GitHub Actions, and nobody else sees your settings.

It reads IACR ePrint, arXiv, [Hexagon](https://hexagonmath.org), GitHub, and mailing lists such as NIST's pqc-forum and the IETF's CFRG. An LLM can add summaries and relevance scores, but is not needed.

## Set it up on GitHub

You need a GitHub account and a Discord channel that you manage.

1. **Copy this repo.** Press **Use this template** → **Create a new repository**, and choose **Private**. Your filters and the list of papers you were sent are stored in the copy. If there is no template button, create an empty private repo and push a clone of this one to it. A fork also works, but it is public and its schedule starts switched off.
2. **Create a webhook.** In Discord, open the channel's settings, then **Integrations** → **Webhooks** → **New Webhook** → **Copy Webhook URL**. Anyone with this URL can post to your channel, so keep it out of files and chats.
3. **Save it as a secret.** In your copy on GitHub, open **Settings** → **Secrets and variables** → **Actions** → **New repository secret**. Name it `DISCORD_PAPERS_WEBHOOK` and paste the URL.
4. **Choose what you want.** Edit `config.yml`. It starts with ePrint papers on a few cryptography topics.
5. **Try it.** Open the **Actions** tab, choose **Digest**, and press **Run workflow**. The first digest holds at most five items per source. After that you get only new ones.

It now runs by itself, with a digest once a day after 06:00 UTC. GitHub sometimes starts scheduled runs late or skips one, so the exact time varies.

## Settings

[`config.example.yml`](config.example.yml) shows every setting. The main choices:

- **Sources.** Each source has its own filter and channel. A source without a filter sends everything.
- **Keywords.** `any`, `all` and `none` match whole words in the title and abstract. Plurals match too, and `*` stands for any ending. A paper by someone in `authors` is always included.
- **Schedule.** `hourly`, `daily`, `weekly` or a cron string, in your `timezone`. The Action wakes every six hours, so for anything more frequent also change the timer in `.github/workflows/digest.yml`.
- **Channels.** `webhook_env` is the name of a secret, never the URL. If you use a name that is not in `.github/workflows/digest.yml` yet, add a line for it there, and in `deep-read.yml` if you use deep reads.

For Slack, create an app with an [incoming webhook](https://docs.slack.dev/messaging/sending-messages-using-incoming-webhooks/). For Teams, use the **Workflows** app and its template for posting to a channel when a webhook request is received.

### Website

A `markdown` channel writes each digest to a file named after its date, such as `2026-12-23.md`, in the folder given by `path`. It needs no secret. The items are in the file's front matter, which site generators such as Jekyll and Hugo can read, so the look is up to your site. Each has a `title`, `link`, `source` and list of `authors`, and may have an `abstract`, `summary`, `score` and `duplicate_of`. A day without new items has no file.

Before you publish abstracts, check that the source allows it. `abstracts` limits them to the sources you name.

### Android app

[`android/`](android) is an app that shows the digests of a `markdown` channel. It reads them from the public GitHub repo they are saved in, so the website itself needs no change.

- It keeps the latest 30 days on the phone, and any papers you star, so they can be read offline.
- Search finds the papers on the phone that have all your keywords in the title, authors, summary or abstract. Put a phrase in quotes.
- It looks for new papers about every two hours and sends one notification when there are some. The settings change how often, or turn notifications off.
- The settings also edit the digest's own config: the keywords, authors, categories and digest days. They are saved as a commit to that repo, so they apply to the website too, from the next digest. This needs a [fine-grained token](https://github.com/settings/personal-access-tokens/new) that can write the contents of that one repo. The app asks for it on the first change and keeps it on the phone, out of backups. Changing a source drops the comments inside its block; the rest of the file stays as it is.

To use it with your own copy, change the repo, folder and config file in [`config.xml`](android/app/src/main/res/values/config.xml), then open `android/` in Android Studio and run it, or build it from the command line with the Android SDK installed:

```bash
cd android && ./gradlew test assembleDebug
```

### Summaries

Add an `llm` block to get a short summary of each item, a relevance score for any source with an `interest` line, and a check on papers with nearly the same title.

- `provider: anthropic` needs the secret `ANTHROPIC_API_KEY`. Each item is one request, which you pay for.
- `provider: ollama` uses a model on your own machine. GitHub's machines can't reach it, so run Morning Math on that machine with cron.

If the LLM fails, you still get the plain matches. Without an LLM, papers with nearly the same title are sent and marked as possible duplicates.

### Deep read

This summarises a whole paper instead of its abstract. In the **Actions** tab, which also works on a phone, choose **Deep read** and paste a link from arXiv or Hexagon. It needs the `llm` block.

ePrint doesn't let programs download its PDFs. For an ePrint paper, save the PDF from your browser and run this on your own machine:

```bash
uv run morning-math deep https://eprint.iacr.org/2026/3551 --pdf paper.pdf
```

### Mailing lists

Subscribe a mailbox that you use only for this to the lists, and save its address and password as the secrets `MAIL_USER` and `MAIL_PASSWORD`. The mailbox must allow IMAP with a password.

## Run it on your own machine

You need [uv](https://docs.astral.sh/uv/).

```bash
uv run morning-math run --dry-run
```

A dry run prints the digest without posting or saving anything. It does fetch every source, and ePrint asks to be read at most once a day, so don't repeat it often.

To post, set the webhook variable and leave out `--dry-run`. Sent items are remembered in `state.json`. With cron, run it every few hours, and the config decides when a digest is due:

```
47 */6 * * * cd /path/to/morning-math && DISCORD_PAPERS_WEBHOOK=... uv run morning-math run
```

`--now` sends the digest without waiting for the schedule, and `uv run morning-math deep <link>` does a deep read of an arXiv or Hexagon paper.

## If something goes wrong

- **A source can't be read:** the other sources still arrive, and the digest ends with a line naming it.
- **A channel can't be reached:** the run fails, the items stay queued, and the next run tries again.
- **Digests stop:** GitHub switches off schedules in public repos after 60 days without activity. Switch it back on in the **Actions** tab.
- **Start again from nothing:** delete the `state` branch, or `state.json` on your own machine.

## Development

```bash
uv run pytest
```

The tests use saved samples and need no network. To add a source, write a module in `morning_math/sources/` with a `fetch` function that returns `Item` records, then add it to `modules()` there and to `SOURCE_OPTIONS` in `config.py`.
