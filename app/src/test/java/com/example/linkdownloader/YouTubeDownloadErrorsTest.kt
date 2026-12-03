package com.example.linkdownloader

import java.util.concurrent.ExecutionException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeDownloadErrorsTest {
    @Test
    fun extractsOriginalDownloadErrorFromWrapped403() {
        val downloadError =
            "DownloadError ERROR: unable to download video data: HTTP Error 403: Forbidden"
        val error = ExecutionException("Download failed", IllegalStateException(downloadError))

        assertEquals(downloadError, http403Message(error))
    }

    @Test
    fun preserves403FromUnsuccessfulYtDlpResponse() {
        val downloadError =
            "DownloadError ERROR: unable to download video data: HTTP Error 403: Forbidden"
        val responseFailure = IllegalStateException(ytDlpFailureMessage(1, downloadError))

        assertEquals(downloadError, http403Message(responseFailure))
    }

    @Test
    fun bothVideoAndAudioHaveDistinctWebmFallbacks() {
        val videoSelectors = youtubeFormatSelectors(audioOnly = false, maxHeight = 720)
        val audioSelectors = youtubeFormatSelectors(audioOnly = true, maxHeight = 720)

        assertEquals(2, videoSelectors.size)
        assertEquals(2, audioSelectors.size)
        assertNotEquals(videoSelectors[0], videoSelectors[1])
        assertNotEquals(audioSelectors[0], audioSelectors[1])
        assertTrue(videoSelectors[1].contains("[ext=webm]"))
        assertTrue(audioSelectors[1].contains("[ext=webm]"))
    }

    @Test
    fun ignoresErrorsWithout403OrForbidden() {
        assertNull(http403Message(IllegalStateException("Network unavailable")))
    }
}
