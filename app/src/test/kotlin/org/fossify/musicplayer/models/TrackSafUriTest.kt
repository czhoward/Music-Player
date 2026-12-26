package org.fossify.musicplayer.models

import android.net.Uri
import org.fossify.musicplayer.helpers.FLAG_SAF_CACHE
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TrackSafUriTest {
    @Test
    fun safTrackUsesDocumentUriInsteadOfMediaStoreId() {
        val documentUri =
            "content://com.android.externalstorage.documents/tree/primary%3AMusic/" +
                "document/primary%3AMusic%2Fsong.mp3"
        val track = Track(
            id = 0,
            mediaStoreId = -123L,
            title = "SAF Song",
            artist = "Artist",
            path = documentUri,
            duration = 180,
            album = "Album",
            genre = "Rock",
            coverArt = "",
            playListId = 0,
            trackId = null,
            discNumber = null,
            folderName = "Music",
            albumId = 0,
            artistId = 0,
            genreId = 0,
            year = 2026,
            dateAdded = 1,
            orderInPlaylist = 0,
            flags = FLAG_SAF_CACHE
        )

        assertEquals(Uri.parse(documentUri), track.getUri())
    }
}
