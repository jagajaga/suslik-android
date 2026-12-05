package me.jagajaga.suslik.meetings

import me.jagajaga.meetingsync.Display
import me.jagajaga.meetingsync.RemoteRecording
import me.jagajaga.meetingsync.UploadBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** A recording the server could not process says why in the server's plain words (`reason`), never its raw `error`. */
class MeetingReasonTest {
  private val raw = "TranscriptionError: empty transcript (exit 3)"
  private val why = "No speech was heard in this recording."

  private fun row(status: String, reason: String?) =
    MeetingData.Recording("r1", null, "Sample.m4a", status, null, null, null, null, null, null, reason = reason)

  private fun remote(status: String, reason: String?) =
    RemoteRecording("r1", "Sample.m4a", status, null, null, null, null, error = raw, reason = reason)

  @Test
  fun theListRowSaysWhy() {
    assertEquals("Processing failed: $why", MeetingLook.status(row("failed", why)))
    // an older server sends no reason
    assertEquals("Processing failed", MeetingLook.status(row("failed", null)))
    assertEquals("Will be tried again: $why", MeetingLook.status(row("retry", why)))
  }

  @Test
  fun theUploadsAndTheBotSayWhyNeverTheRawError() {
    assertEquals("Failed on the server: $why", UploadBook.failedLine(remote("failed", why)))
    assertEquals("Failed on the server", UploadBook.failedLine(remote("failed", null)))
    assertEquals("Will be tried again: $why", UploadBook.retryLine(remote("retry", why)))
    for (s in listOf("failed", "retry")) for (r in listOf(why, null)) {
      assertFalse(Display.line(remote(s, r)).contains("TranscriptionError"))
    }
  }
}
