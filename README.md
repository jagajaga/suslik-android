# Suslik for Android

An Android client for a personal AI assistant: every chat is a conversation with your own
assistant bot (an OpenClaw agent) running behind a small self-hosted
server, the Suslik gateway (`suslik/` in the [suslik](https://github.com/jagajaga/suslik) repository). Next to the chats it shows the
assistant's meetings (recordings, transcripts, summaries), people, notes, graphs, memory and inbox.

It is built on the [Telegram X](https://github.com/TGX-Android/Telegram-X) user interface, but it
does not use Telegram: no Telegram account, phone number or network. TDLib is replaced by a
pure-Java engine (`sus/`) that talks to the gateway over HTTPS and WebSocket.

**Status:** a personal project, developed for one user and their server. It works day to day, but
there are no stability promises and no support. Issues and patches are welcome; expect the code to move
fast. Design notes: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

Suslik is three repositories: [suslik](https://github.com/jagajaga/suslik) (the assistant stack, the gateway
under `suslik/`, the meetings server under `suslik/meetings`, the setup page under `setup/`), this one (the
Android app) and [suslik-mac](https://github.com/jagajaga/suslik-mac) (the Mac app).

## Try it without a server (offline demo)

On the sign-in screen type `demo` as the server and `demo` as the password. The app then runs on
built-in sample data (chats, meetings, people, notes, graphs), nothing leaves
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
`:meetingsync-core` (`meetingsync/core/`: uploader, folder watcher, meetings server API) is a plain
directory of this tree, not a submodule; it came from the meeting-sync project, whose server is now the
meetings service in `suslik/meetings` (`meetingsync/README.md`).

## Point it at your own server

Run the gateway ([`suslik/`](https://github.com/jagajaga/suslik/tree/main/suslik) in the suslik repository,
see its README) in front of your assistant. Then sign the app in, one of two ways:

- **Setup link.** The server's setup page shows a QR code. Scanned with the phone's camera it opens
  `https://<server>/pair?code=…`, a landing page that hands the code over to the app (`suslik://pair`); the
  app asks to confirm the server and pairs. The same link pasted into the sign-in screen's server field pairs
  too. There is no field for typing a code.
- **Password.** Enter the gateway's base URL as the server (for example
  `https://suslik.example.com/secure/suslik-app`), then the username, password and 6-digit authenticator code
  your gateway's sign-in accepts.

A passkey can be added afterwards (menu → *Add a passkey*) as a backup sign-in.

## Use

- The pencil button starts a new chat with the bot; long-press a chat to rename, pin, archive or
  delete it.
- Replies stream in live, with "typing" while the bot works. Markdown is rendered.
- Attach photos, videos, files of any size and voice notes (hold the mic button).

## Development

### Same features as the Mac app

**Every app (Android, Mac, iPhone) has every feature.** Only two things may differ: a feature that belongs to some
apps on purpose (`platform_specific` in the registry, with the reason; listed below the gaps), and a gap that is being
worked on, with its open issue. The registry is `suslik/features.yml` in jagajaga/suslik, next to the server (rules:
its `suslik/docs/FEATURES.md`); this repo keeps a copy (`features.yml`, `scripts/features.py`) that CI holds to
jagajaga/suslik's `main`. The rules for a change are in [CONTRIBUTING.md](CONTRIBUTING.md#every-app-has-every-feature);
`scripts/check-features.sh` is the check and `scripts/parity-report` prints the gaps.

Where this app stands (generated from `features.yml` by `scripts/docs_check.py --write`):

<!-- generated:features -->
| App | done | partial | missing | not here on purpose |
|---|---|---|---|---|
| Android | 188 | 8 | 11 | 13 |

**Android: 19 gaps**, each with its issue:

- `asks.first_askers` missing (jagajaga/suslik-android#51)
- `asks.outgoing` missing (jagajaga/suslik-android#52)
- `auth.pair.show_code` missing (jagajaga/suslik-android#25)
- `chats.auto_rename` missing (jagajaga/suslik-android#23)
- `peers.ask` missing (jagajaga/suslik-android#52)
- `peers.pair` missing (jagajaga/suslik-android#52)
- `peers.rejoin` missing (jagajaga/suslik-android#52)
- `peers.remove` missing (jagajaga/suslik-android#52)
- `peers.revoke` missing (jagajaga/suslik-android#52)
- `peers.verify` missing (jagajaga/suslik-android#52)
- `settings.time_zone` missing (jagajaga/suslik-android#60)
- `asks.decide` partial (jagajaga/suslik-android#53)
- `chat.inspector` partial (jagajaga/suslik-android#26)
- `chat.selection.document` partial (jagajaga/suslik-android#26)
- `circles.calendars` partial (jagajaga/suslik-android#51)
- `circles.edit` partial (jagajaga/suslik-android#51)
- `circles.settings` partial (jagajaga/suslik-android#51)
- `connect.extensions` partial (jagajaga/suslik-android#25)
- `inbox.reply` partial (jagajaga/suslik-android#24)

App-specific on purpose (not gaps):

- `auth.passkey_sign_in` (not on Mac or iPhone): Android-only by owner decision: passkeys on Apple need an associated domain on each self-hosted server
- `auth.passkeys.add` (not on Mac or iPhone): Android-only by owner decision: passkeys on Apple need an associated domain on each self-hosted server
- `chat.newline_key` (not on Android or iPhone): A hardware keyboard's Shift-Return; a phone's on-screen Enter already makes a new line
- `meetings.call_record` (not on Android or iPhone): Phones can't record another app's call
- `meetings.upload.settings` (not on Mac or iPhone): Android's own recorder app writes to a folder the app watches; the Mac and the iPhone upload a picked file
- `updates.self` (not on iPhone): The App Store and TestFlight update the iPhone app
- `quick_ask` (not on Android or iPhone): A global keyboard shortcut and a floating panel over every app are a desktop thing
- `menu_bar` (not on Android or iPhone): The menu bar exists only on the Mac
- `keyboard_shortcuts` (not on Android or iPhone): The Mac is used with a keyboard; the phones are touch first
- `live.call_audio` (not on Android or iPhone): Android and iOS give no app another app's call sound; phones follow a Mac's call (live.companion) or listen to the room (live.room)
- `live.panel` (not on Android or iPhone): A floating window over every app is a desktop thing; the phones show the live screen and live.control
- `live.control` (not on Mac): The Mac starts and stops it from its menu bar (menu_bar, live.panel)
- `live.diagnostics` (not on Android or iPhone): It reports the Mac's capture of a call's sound (live.call_audio), which the phones don't do
- `local_mcp.host` (not on Android or iPhone): Local MCP servers and the browser they drive run on a desktop computer
- `local_mcp.firefox` (not on Android or iPhone): Local MCP servers and the browser they drive run on a desktop computer
- `local_mcp.relay` (not on Android or iPhone): Local MCP servers and the browser they drive run on a desktop computer
- `local_mcp.activity` (not on Android or iPhone): Local MCP servers and the browser they drive run on a desktop computer
- `setup.local_mac` (not on Android or iPhone): The Suslik server runs on a computer, not a phone
<!-- /generated:features -->

### Safety checks

The "Safety guards" job of `.github/workflows/ci.yml` runs on every pull request and every push to `spike`,
`main` and `experimental`: gitleaks (pinned) over the tree and the new commits, `scripts/check_workflows.py` (no
`pull_request_target`; every self-hosted job is limited to this repository, never a fork's pull request, and the
APK build server runs no pull request at all), and the tests of the release job and of the setup-link intent
filters, and `scripts/docs_check.py` (with its self-test `scripts/test_docs_check.py`): the generated tables in the
docs match the code, every relative link and `#anchor` resolves, and every repository path in backticks exists
(`python3 scripts/docs_check.py --write` regenerates the tables). Demo data and test fixtures use `example.com` /
`.example` addresses only.

## Releases and updates

CI runs only on self-hosted runners on the project's Linux CI build server (no GitHub-hosted runners while the
repository is private). The APK is built there by `android-builder.yml` from persistent build slots when the
repository variable `USE_BUILDER` is `true`, otherwise by a job of `ci.yml` on the same runners. A push to `spike`
or `main` whose APK passes the launch smoke on the emulator is released on GitHub, and only there: CI sends the app
to no server. After checking the APK is signed with the release key (`.github/release-cert.sha256`), the release
job makes the release `v<version>` as a prerelease (the upstream channel; never marked latest), with three files:

- `suslik.apk`, the app (the setup page links to `releases/latest/download/suslik.apk`, which is the stable one);
- `SHA256SUMS`, its checksum;
- `update.json`, what the in-app updater needs:
  `{"versionCode":123,"versionName":"1.2.3","sha256":"<hex>","size":<bytes>,"notes":["..."]}`, where `notes` are
  the `Changelog:` lines since the previous release (`scripts/release-notes.py`).

Release channels: a prerelease is upstream; the workflow `promote.yml` ("Promote to stable", run by hand) turns an
existing prerelease (by default the newest) into a full release marked latest, without rebuilding it. That is
stable, and what `releases/latest` and the public download link mean. Each Suslik server fetches the newest release
of its channel itself (prereleases only when the server's channel is upstream; Settings ▸ Updates changes it) and
serves it to its apps as `/app/version.json` and `/app/suslik.apk`; the app updates itself from the server it is
signed in to. The version number is one above the highest `vX.Y.Z` released or tagged, prereleases included
(`scripts/next-version.sh`, reading them with the run's own GitHub token; a local build uses `VERSION` as is).

Suslik Exp is the experimental channel: a separate app ("Suslik Exp", its own application id and data, an EXP badge
on the icon) installed next to Suslik, built from the branch `experimental` (`spike` plus experimental features,
merged up from `spike` daily by `experimental-sync.yml`). Each gated build of it is released as the prerelease
`exp-<version>` with `suslik-exp.apk`, `SHA256SUMS` and `update-exp.json`, never as latest and never with Suslik's
file names; an experimental Suslik server serves those to its apps. Its version is one above the highest `vX.Y.Z` or
`exp-X.Y.Z` (`scripts/next-version.sh android-exp`); `promote.yml` never makes it stable.

Branch builds go to draft releases (`emulator-apk-<branch>`, emulator screenshots in `captures-<branch>`), which
never count as the latest release. Every job is limited to this repository, so in a fork no CI job runs; the
engine tests and the guard scripts run locally. The manual emulator workflow's gateway mode signs in to the server
in the `SUSLIK_TEST_SERVER` secret, meant to be a disposable test server (unset by default).

## Licence

GPL-3.0-or-later, like Telegram X: see [LICENSE](LICENSE) and [NOTICE](NOTICE) (what was changed
and by whom). Third-party components: [docs/THIRDPARTY.md](docs/THIRDPARTY.md).
