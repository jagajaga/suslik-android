# Суслик (Suslik) for Android

An Android client for a personal AI assistant: every chat is a conversation with your own
assistant bot (an OpenClaw agent) running behind a small self-hosted
server, [suslik-gateway](https://github.com/jagajaga/suslik-gateway). Next to the chats it shows the
assistant's meetings (recordings, transcripts, summaries), people, notes, graphs and inbox.

It is built on the [Telegram X](https://github.com/TGX-Android/Telegram-X) user interface, but it
does not use Telegram: no Telegram account, phone number or network. TDLib is replaced by a
pure-Java engine (`sus/`) that talks to the gateway over HTTPS and WebSocket.

**Status:** a personal project, developed for one user and their server. It works day to day, but
there are no releases, no stability promises and no support. Issues and patches are welcome; expect
the code to move fast. Design notes: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Try it without a server (offline demo)

On the sign-in screen type `demo` as the server and `demo` as the password. The app then runs on
built-in sample data (an invented cast: chats, meetings, people, notes, graphs), nothing leaves
the phone. CI uses the same demo to capture every screen on an emulator
(`.github/scripts/smoke.sh`).

## Build

Prerequisites are those of Telegram X: JDK 25 (CI uses Temurin 25 for the app, 21 for the engine tests), the Android SDK and NDK, about 4 GB of free RAM
(a clean release build peaks at 3.5 GB; `gradle.properties` caps the Gradle and Kotlin heaps at 3 GB and 1 GB) and a
lot of disk. The original build notes are in
[docs/TELEGRAM-X-README.md](docs/TELEGRAM-X-README.md); `scripts/setup.sh` installs the SDK parts.

1. Clone with submodules: `git clone --recurse-submodules --shallow-submodules <this repo>`.
2. Copy `local.properties.sample` to `local.properties` and fill it in. The values that matter:
   - `sdk.dir`: your Android SDK;
   - `app.id`, `app.name`: your own package id and name;
   - `app.download_url`: a public page about your build (Telegram X shows it in invite texts and in
     *Check for updates* when the app was not installed from a store), e.g. this repository's page.
     It is not a server: the app has no built-in server, a fresh install asks for one, and in-app
     updates come from the server you signed in to.
   - `keystore.file`: optional, for a signed build.
3. `./gradlew :app:assembleLatestRelease -Pabi=arm64`

The engine (`sus/`) can also be tested on its own: its tests compile and run with plain `javac` and
JUnit, without Android tooling: `scripts/engine-tests.sh --fetch DIR` once, then
`JARS=DIR scripts/engine-tests.sh` (CI's "Engine unit tests" runs exactly that).
`:meetingsync-core` (`meetingsync/core/`: uploader, folder watcher, meetings server API) is part of
this tree; it came from the meeting-sync project (`meetingsync/README.md`).

## Point it at your own server

Run [suslik-gateway](https://github.com/jagajaga/suslik-gateway) (see its README) in front of your
assistant. In the app, enter the gateway's base URL as the server (for example
`https://suslik.example.com/secure/suslik-app`), then the username, password and 6-digit
authenticator code your gateway's sign-in accepts. A passkey can be added afterwards (menu →
*Add a passkey*) as a backup sign-in.

## Use

- The pencil button starts a new chat with the bot; long-press a chat to rename, pin, archive or
  delete it.
- Replies stream in live, with "typing" while the bot works. Markdown is rendered.
- Attach photos, videos, files of any size and voice notes (hold the mic button).

## Development

### Same features as the Mac app

**A feature lands on both apps, or the registry says why not.** The registry is `suslik/features.yml` in
jagajaga/suslik, next to the server (rules: its `suslik/docs/FEATURES.md`); this repo keeps a copy (`features.yml`,
`scripts/features.py`) so CI works offline.

- Mark the code that implements a feature with a comment `// feature: <id>` (the id from `features.yml`).
- `scripts/check-features.sh` (CI) fails when a feature that is done/partial here has no marker, a marker names an
  unknown id or one the registry does not list as done/partial here, or a feature is done on one app and `missing`
  on the other without `deferred: <reason>`.
- New or changed feature: update `suslik/features.yml` in jagajaga/suslik first, then `scripts/sync-features.sh` here
  (`SUSLIK_SERVER_DIR=<jagajaga/suslik checkout>` to sync from a local branch), add the markers, commit both.
- `scripts/parity-report` prints what each app lacks.

### Public-safety checks

The "Public safety" job of `.github/workflows/ci.yml` runs on every pull request and every push to `spike` and
`main`: gitleaks (pinned) over
the tree and the new commits, `scripts/check_public_safety.py` (private terms, stored only as
keyed hashes in `.public-safety/deny.hmac`; it needs the owner's key, so without it, as in a fork,
it says so and passes) and `scripts/check_workflows.py` (no `pull_request_target`,
and the self-hosted build server never runs a pull request or a fork). Demo data and test fixtures
use invented people and `example.com` / `.example` addresses only.

## The author's own deployment

The author's builds run on the self-hosted build server (`android-builder.yml`) when the repository
variable `USE_BUILDER` is set, otherwise on GitHub's runners (`ci.yml`). They publish
each green build for in-app update to the author's gateway, whose address is the repository secret
`SUSLIK_SERVER` (never committed; `scripts/next-version.sh` reads the published version from it,
and without it uses `VERSION` as is). These
workflows need the author's secrets and runner, so in a fork only the engine tests and the
public-safety job will pass.

## Licence

GPL-3.0-or-later, like Telegram X: see [LICENSE](LICENSE) and [NOTICE](NOTICE) (what was changed
and by whom). Third-party components: [docs/THIRDPARTY.md](docs/THIRDPARTY.md).
