# Contributing

How to build, test and release is in the [README](README.md); how the app is put together is in
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md); formatting and naming are in [docs/CODE_STYLE.md](docs/CODE_STYLE.md).
This page holds the rules for what the app tells its user.

## Every app has every feature

A new user-facing feature lands on all three apps (Android, Mac, iPhone) in the same set of pull requests. When one
app can't have it yet, `suslik/features.yml` in jagajaga/suslik says so for that app, in one of two ways:
`platform_specific`, with the reason it belongs to the other apps only (a Mac menu bar item, an Android tile); or
`missing`/`partial`, with `<app>_deferred:` naming an open issue in the app's repository. The README lists every gap
by id with its issue, so the count goes down only by landing them. `scripts/check-features.sh` (CI) holds this:

- the vendored registry (`features.yml`, `scripts/features.py`) is jagajaga/suslik's `main`
  (`scripts/sync-features.sh` refreshes it; on `experimental`, its pull requests and pushes, jagajaga/suslik's
  `experimental`: `scripts/features_ref.py` picks the branch named like the pull request's base or the pushed branch
  when it is a channel, `main` otherwise, and CI fails when that branch cannot be read), except this app's own rows: the pull request that lands a feature flips
  its row here (to `done`, dropping the `_deferred`), and a small jagajaga/suslik pull request copies the flip to
  `main` right after the merge. Never mark this app done in jagajaga/suslik before its code is merged. A row `main`
  has done that this branch lacks is pending: a warning on a pull request, an error on this repository's main branch;
- a `// feature: <id>` marker on the screen that shows each feature the app has, in screen code only (`app/src/main/java/me/jagajaga/suslik/`; not Telegram X's code or `sus/`);
- the gateway routes the app calls, listed in `gateway-calls.txt`, agree with the registry: no route of a feature the app
  lacks, and at least one route of each feature it has;
- a test tagged `// feature: <id>` for each feature done here (a warning for now, listing the untested ones);
- every issue a gap here names is open.

Rules: `suslik/docs/FEATURES.md` in jagajaga/suslik.

## UI truth

Everything a screen says must be true, the same wherever it is said, and in words the owner uses.

- **One source of truth.** A fact (is a source on, how much of it is in memory, is it current, is an update out)
  is read from one field of one answer, by one model function, and every screen that shows it shows that. No
  screen works a fact out again from other fields or keeps its own rule ("behind after 3 days").
- **The status lifecycle.** An action the user starts ("Feed now", "Run now", "Check for updates") goes
  queued → running since a local time → done with what it did ("12 new days", "nothing new"), or failed with a
  plain reason. It is never "done" before it finished, never "done" without a result, and the app keeps
  following it until it has an outcome. An unknown state is never shown as its raw value.
- **Plain words.** No internal names (namespace, episode, the graph, container, HTTP codes, exception text, ids)
  and no hard line breaks inside a sentence: the text view wraps. An empty or zero value says why it is empty.
- **Local time.** Every time, day and "ago" goes through `When` (`sus/src/main/java/me/jagajaga/suslik/core/When.java`):
  the phone's time zone, the app's date locale and the phone's 12/24-hour setting. The server's times arrive as
  epoch seconds or ISO strings with their offset; an ISO time is never cut to its first ten characters (that is
  the day in UTC, not the user's day), and the server's clock text ("daily at 12:00") is shown only when the
  server sends nothing better.

### The guards

These tests fail when a rule above is broken; each prints what to do instead.

| Rule | Guard | Allowlist |
|---|---|---|
| Local time | `sus/src/test/java/me/jagajaga/suslik/core/LocalTimeGuardTest.java`: no date formatter, hard "HH:mm" or cut ISO time outside `When` | `sus/src/test/resources/guards/local-time-allowlist.txt` (file names, protocol stamps, demo data, each with why) |
| Plain words | `sus/src/test/java/me/jagajaga/suslik/core/UiWordsGuardTest.java`: no internal name (namespace, episode, "in the graph", HTTP codes, exception names, file names, MCP…) in a UI string | `sus/src/test/resources/guards/ui-words-allowlist.txt` |
| Plain words | `sus/src/test/java/me/jagajaga/suslik/core/UiLineBreaksGuardTest.java`: no line break inside a sentence, no prose cut by a character count | |
| Plain words | `sus/src/test/java/me/jagajaga/suslik/core/PlainReasonGuardTest.java`: a failure reaches a toast only through `PlainReason` | |
| Plain words | `sus/src/test/java/me/jagajaga/suslik/core/SubtitleWrapGuardTest.java`: a row's grey line wraps, never "…" | |
| The status lifecycle | `sus/src/test/java/me/jagajaga/suslik/core/ActionStatusTest.java`: every action line ("Feed now", "Run now", "Restart", "Check the folder now") from `ActionStatus`: "Done" never without what it did, the asking never shown as done, an unknown state never raw, a failure always with a plain reason | |
| One source of truth | `sus/src/test/java/me/jagajaga/suslik/core/OneStateGuardTest.java`: a source's old memory fields (`episodes`, `ready`, `inGraph`, a connector's `memory.on`, the catalog's `status`) are read only by the parsers and the state's fallback | `sus/src/test/resources/guards/one-state-allowlist.txt` |
| One source of truth | `sus/src/test/java/me/jagajaga/suslik/core/SourceRowLeadGuardTest.java`: every row in Memory ▸ Sources leads with its state | |
| One source of truth | `sus/src/test/java/me/jagajaga/suslik/core/SourceStateTest.java`: the screens say the same words for one state, schedules and last runs line up in the phone's zone, and the demo passes the same checks as real data | |
