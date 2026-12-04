package com.sambasync.tool.core.samba

import com.sambasync.tool.data.model.SmbFileInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmbThumbnailFileTest {
    private val video = SmbFileInfo("clip.M4V", "smb://nas/share/clip.M4V", 1000, 1234, false,
        mimeType = "video/mp4", remoteIdentity = "listed-root|42")

    @Test fun browserPreviewAndThumbnailRecognizeM4vMovies() {
        assertTrue(video.isVideo())
    }

    @Test fun thumbnailMatchesOnlyTheListedFileVersionOnTheSameShare() {
        assertTrue(video.matchesThumbnailEntry("listed-root", 42, 1000, 1234))
        assertFalse(video.matchesThumbnailEntry("another-root", 42, 1000, 1234))
        assertFalse(video.matchesThumbnailEntry("listed-root", 41, 1000, 1234))
        assertFalse(video.matchesThumbnailEntry("listed-root", 42, 999, 1234))
        assertFalse(video.matchesThumbnailEntry("listed-root", 42, 1000, 1233))
        assertFalse(video.copy(remoteIdentity = null).matchesThumbnailEntry("listed-root", 42, 1000, 1234))
        assertFalse(video.copy(remoteIdentity = "listed-root|0").matchesThumbnailEntry("listed-root", 0, 1000, 1234))
    }
}
