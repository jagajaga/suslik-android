# meetingsync

`meetingsync/core` is the Gradle project `:meetingsync-core`: the meetings server API client, upload logic,
folder watcher and resumable uploader that Suslik's Meetings and People screens use. It is an ordinary directory
of this repository (not a git submodule) and is maintained here. The app reaches the meetings server only through
the gateway's `/api/v1/meetings` proxy, with the app's own session.

Its sources (`core/src/main`) came from the Android module of the meeting-sync project
(`android/meetingsync-core/src/main`), which was published under AGPL-3.0-only. meeting-sync has since joined the
[suslik](https://github.com/jagajaga/suslik) repository: its server is now Suslik's meetings service
(`suslik/meetings`), and its separate repository is gone. Its copyright holder, who is also its sole author, relicensed these files under the
GNU General Public License version 3 or later (GPL-3.0-or-later), the licence of this repository (see `LICENSE`).
Each copied file carries an `SPDX-License-Identifier: GPL-3.0-or-later` header.
