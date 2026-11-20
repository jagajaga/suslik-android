// SPDX-License-Identifier: GPL-3.0-or-later
// From the meeting-sync project (see meetingsync/README.md).

package me.jagajaga.meetingsync

import me.jagajaga.meetingsync.core.R

/**
 * What the app embedding Meeting Sync's code supplies. The Meeting Sync app installs one with its
 * build defaults; Suslik installs one that points at its gateway and uses its own session token.
 */
interface MeetingSyncHost {
    /** Server used when the user has not set one. */
    val defaultServer: String

    /** Token used when the user has not set one (empty: not configured). */
    val defaultToken: String

    /** Server and token to use regardless of the user's settings (Suslik: its gateway and session). */
    val fixedServer: String? get() = null
    val fixedToken: String? get() = null

    /** Notification channel and small icon of the upload foreground worker. */
    val uploadChannelId: String get() = MeetingSync.CHANNEL_UPLOADS
    val uploadSmallIcon: Int get() = R.drawable.ic_stat_upload
}

object MeetingSync {
    const val CHANNEL_UPLOADS = "uploads"

    @Volatile
    var host: MeetingSyncHost = object : MeetingSyncHost {
        override val defaultServer = ""
        override val defaultToken = ""
    }
}
