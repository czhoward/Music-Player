package org.fossify.musicplayer.extensions

import android.app.Activity
import android.content.ContentUris
import android.provider.MediaStore
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.dialogs.PropertiesDialog
import org.fossify.commons.extensions.rescanPaths
import org.fossify.commons.extensions.sharePathsIntent
import org.fossify.musicplayer.BuildConfig
import org.fossify.musicplayer.dialogs.SelectPlaylistDialog
import org.fossify.musicplayer.helpers.FLAG_SAF_CACHE
import org.fossify.musicplayer.helpers.RoomHelper
import org.fossify.musicplayer.models.Track
import kotlin.coroutines.resume

fun BaseSimpleActivity.addTracksToPlaylist(tracks: List<Track>, callback: () -> Unit) {
    SelectPlaylistDialog(this) { playlistId ->
        val tracksToAdd = ArrayList<Track>()
        tracks.forEach {
            it.id = 0
            it.playListId = playlistId
            tracksToAdd.add(it)
        }

        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                RoomHelper(this@addTracksToPlaylist).insertTracksWithPlaylist(tracksToAdd)
            }
            callback()
        }
    }
}

fun Activity.maybeRescanTrackPaths(tracks: List<Track>, callback: (tracks: List<Track>) -> Unit) {
    val mediaStoreTracks = tracks.filter { it.flags and FLAG_SAF_CACHE == 0 }
    val tracksWithoutId = mediaStoreTracks.filter {
        it.mediaStoreId == 0L
    }
    if (tracksWithoutId.isNotEmpty()) {
        val pathsToRescan = tracksWithoutId.map { it.path }
        rescanPaths(pathsToRescan) {
            for (track in mediaStoreTracks) {
                if (track.mediaStoreId == 0L) {
                    track.mediaStoreId = getMediaStoreIdFromPath(track.path)
                }
            }

            callback(mediaStoreTracks)
        }
    } else {
        callback(mediaStoreTracks)
    }
}

suspend fun Activity.awaitFolderTracks(path: String, rescanWrongPaths: Boolean): ArrayList<Track> =
    suspendCancellableCoroutine { continuation ->
        getFolderTracks(path, rescanWrongPaths) { tracks ->
            if (continuation.isActive) {
                continuation.resume(tracks)
            }
        }
    }

fun Activity.showTrackProperties(selectedTracks: List<Track>) {
    val selectedPaths = selectedTracks.map { track ->
        track.path.ifEmpty {
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, track.mediaStoreId).toString()
        }
    }

    if (selectedPaths.size <= 1) {
        PropertiesDialog(this, selectedPaths.first(), false)
    } else {
        PropertiesDialog(this, selectedPaths, false)
    }
}

fun Activity.ensureActivityNotDestroyed(callback: () -> Unit) {
    if (!isFinishing && !isDestroyed) {
        callback()
    }
}

fun Activity.shareFiles(tracks: List<Track>) {
    val paths = tracks.map { it.path }
    sharePathsIntent(paths, BuildConfig.APPLICATION_ID)
}
