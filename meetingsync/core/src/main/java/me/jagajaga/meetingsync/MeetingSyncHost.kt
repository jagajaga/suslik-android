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

    /**
     * Server and token to use regardless of the user's settings (Suslik: its gateway and sign-in), from one read of
     * the sign-in, never one value of one sign-in with one of another. Null: the settings'.
     */
    val fixedAccess: Access? get() = null

    /** An upload waits because the sign-in's account isn't known yet: the host may ask its server again. */
    fun accountUnknown() { }

    /**
     * A scan kept back [count] recordings that were already in the folder when another account signed in: the host
     * tells the user, who chooses to upload them to this account or only new ones.
     */
    fun switchedRecordings(context: android.content.Context, count: Int) { }

    /** Notification channel and small icon of the upload foreground worker. */
    val uploadChannelId: String get() = MeetingSync.CHANNEL_UPLOADS
    val uploadSmallIcon: Int get() = R.drawable.ic_stat_upload
}

/**
 * A server and its token read together ([Prefs.access]), and whose they are: [owner] (the account, null while not
 * known), [signIn] (this sign-in) and [ownerLabel] (the account in words). [accounts]: false where there are no
 * accounts to tell apart (the demo, meeting-sync's own settings): queued recordings then carry no owner.
 */
class Access(
    val server: String,
    val token: String,
    val owner: String? = null,
    val signIn: String? = null,
    val ownerLabel: String = "",
    val accounts: Boolean = false,
) {
    val configured: Boolean get() = server.isNotBlank() && token.isNotBlank()
}

object MeetingSync {
    const val CHANNEL_UPLOADS = "uploads"

    @Volatile
    var host: MeetingSyncHost = object : MeetingSyncHost {
        override val defaultServer = ""
        override val defaultToken = ""
    }
}
