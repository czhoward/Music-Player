package org.fossify.musicplayer.helpers

import android.app.Application
import android.content.ContentUris
import android.media.MediaMetadataRetriever
import android.media.MediaMetadataRetriever.*
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.MediaStore.Audio
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.fossify.commons.extensions.*
import org.fossify.musicplayer.R
import org.fossify.musicplayer.extensions.audioHelper
import org.fossify.musicplayer.extensions.config
import org.fossify.musicplayer.models.*
import java.util.Locale

/**
 * This singleton class manages the process of querying [MediaStore] for new audio files, scanning a user-granted SAF folder, and removing outdated
 * files from the local cache. It ensures that only one scan is running at a time to avoid unnecessary expenses and conflicts.
 */
class SimpleMediaScanner(private val context: Application) {

    private val scanScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val config = context.config
    private var scanning = false
    private var showProgress = false
    private var onScanComplete: ((complete: Boolean) -> Unit)? = null

    private val newTracks = arrayListOf<Track>()
    private val newAlbums = arrayListOf<Album>()
    private val newArtists = arrayListOf<Artist>()
    private val newGenres = arrayListOf<Genre>()

    private var notificationHelper: NotificationHelper? = null
    private var notificationHandler: Handler? = null
    private var lastProgressUpdateMs = 0L

    fun isScanning(): Boolean = scanning

    /**
     * Initiates the scanning process for new audio files, artists, and albums. Since a SAF scan can be slow, the [callback] parameter is
     * triggered in two stages to ensure that the UI is updated as soon as possible.
     */
    @Synchronized
    fun scan(progress: Boolean = false, callback: ((complete: Boolean) -> Unit)? = null) {
        onScanComplete = callback
        showProgress = progress
        maybeShowScanProgress()

        if (scanning) {
            return
        }

        scanning = true
        scanScope.launch {
            try {
                scanMediaStore()
                onScanComplete?.invoke(false)
                scanSafFolder()

                cleanupDatabase()
                onScanComplete?.invoke(true)
            } catch (ignored: Exception) {
            } finally {
                if (showProgress && newTracks.isEmpty()) {
                    context.toast(org.fossify.commons.R.string.no_items_found)
                }

                newTracks.clear()
                newAlbums.clear()
                newArtists.clear()
                newGenres.clear()
                scanning = false
                hideScanProgress()
            }
        }
    }

    /**
     * Scans [MediaStore] for audio files. Querying [MediaStore.Audio.Artists] and [MediaStore.Audio.Albums] is not necessary in this context, we
     * can manually group tracks by artist and album. However, this approach would require fetching album art bitmaps repeatedly
     * using [MediaMetadataRetriever] instead of utilizing the cached version provided by [MediaStore]. This may become a necessity when we add more nuanced
     * features e.g. group albums by `ALBUM-ARTIST` instead of `ARTIST`
     */
    private fun scanMediaStore() {
        newTracks += getTracksSync()
        newArtists += getArtistsSync()
        newAlbums += getAlbumsSync()
        newGenres += getGenresSync()
        // ignore tracks from excluded folders and tracks with no albums, artists
        val albumIds = newAlbums.map { it.id }
        val artistIds = newArtists.map { it.id }
        val excludedFolders = config.excludedFolders
        val tracksToExclude = mutableSetOf<Track>()
        for (track in newTracks) {
            if (track.path.getParentPath() in excludedFolders) {
                tracksToExclude.add(track)
                continue
            }

            if (track.albumId !in albumIds || track.artistId !in artistIds) {
                tracksToExclude.add(track)
            }
        }

        newTracks.removeAll(tracksToExclude)

        // update album, track count if any tracks were excluded
        for (album in newAlbums) {
            val tracksInAlbum = newTracks.filter { it.albumId == album.id }
            album.trackCnt = tracksInAlbum.size
            if (album.trackCnt > 0) {
                album.dateAdded = tracksInAlbum.first().dateAdded
            }
        }

        for (artist in newArtists) {
            artist.trackCnt = newTracks.filter { it.artistId == artist.id }.size
            val albumsByArtist = newAlbums.filter { it.artistId == artist.id }
            artist.albumCnt = albumsByArtist.size
            artist.albumArt = albumsByArtist.firstOrNull { it.coverArt.isNotEmpty() }?.coverArt.orEmpty()
        }

        for (genre in newGenres) {
            val genreTracks = newTracks.filter { it.genreId == genre.id }
            genre.trackCnt = genreTracks.size
            genre.albumArt = genreTracks.firstOrNull { it.coverArt.isNotEmpty() }?.coverArt.orEmpty()
        }

        // remove invalid albums, artists
        newAlbums.removeAll { it.trackCnt == 0 }
        newArtists.removeAll { it.trackCnt == 0 || it.albumCnt == 0 }
        newGenres.removeAll { it.trackCnt == 0 }

        updateAllDatabases()
    }

    private fun scanSafFolder() {
        val folderUri = config.safFolderUri
        if (folderUri.isEmpty()) {
            return
        }

        val uri = Uri.parse(folderUri)
        val hasPersistedReadGrant = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission
        }
        if (!hasPersistedReadGrant) {
            config.safFolderUri = ""
            return
        }

        val folder = DocumentFile.fromTreeUri(context, uri) ?: return
        val tracks = arrayListOf<Track>()
        findSafAudioFiles(folder, tracks)
        if (tracks.isEmpty()) {
            return
        }

        assignSafMetadata(tracks)

        newTracks += tracks.filter { track -> track.path !in newTracks.map { it.path } }
        updateSafCounts()
        updateAllDatabases()
    }

    private fun assignSafMetadata(tracks: List<Track>) {
        tracks.forEach { track ->
            track.mediaStoreId = stableSafId(track.path)
            track.artistId = getOrCreateSafArtist(track.artist).id
            track.albumId = getOrCreateSafAlbum(track).id
            track.genreId = getOrCreateSafGenre(track.genre)?.id ?: 0L
        }
    }

    private fun getOrCreateSafArtist(name: String): Artist =
        newArtists.firstOrNull { it.title == name } ?: Artist(
            id = stableSafId("artist:$name"),
            title = name,
            albumCnt = 0,
            trackCnt = 0,
            albumArt = ""
        ).also { newArtists.add(it) }

    private fun getOrCreateSafAlbum(track: Track): Album =
        newAlbums.firstOrNull { it.title == track.album && it.artist == track.artist } ?: Album(
            id = stableSafId("album:${track.artist}:${track.album}"),
            artist = track.artist,
            title = track.album,
            coverArt = "",
            year = track.year,
            trackCnt = 0,
            artistId = track.artistId,
            dateAdded = track.dateAdded
        ).also { newAlbums.add(it) }

    private fun getOrCreateSafGenre(name: String): Genre? {
        if (name.isEmpty()) {
            return null
        }
        return newGenres.firstOrNull { it.title == name } ?: Genre(
            id = stableSafId("genre:$name"),
            title = name,
            trackCnt = 0,
            albumArt = ""
        ).also { newGenres.add(it) }
    }

    private fun updateSafCounts() {
        for (album in newAlbums) {
            val tracksInAlbum = newTracks.filter { it.albumId == album.id }
            album.trackCnt = tracksInAlbum.size
            if (tracksInAlbum.isNotEmpty()) {
                album.dateAdded = tracksInAlbum.first().dateAdded
            }
        }
        for (artist in newArtists) {
            val albumsByArtist = newAlbums.filter { it.artistId == artist.id }
            artist.albumCnt = albumsByArtist.size
            artist.trackCnt = newTracks.count { it.artistId == artist.id }
        }
        for (genre in newGenres) {
            genre.trackCnt = newTracks.count { it.genreId == genre.id }
        }
    }

    private fun updateAllDatabases() {
        context.audioHelper.apply {
            insertTracks(newTracks)
            insertAlbums(newAlbums)
            insertArtists(newArtists)
            insertGenres(newGenres)
        }
        updateAllTracksPlaylist()
    }

    private fun updateAllTracksPlaylist() {
        if (!config.wasAllTracksPlaylistCreated) {
            val allTracksLabel = context.resources.getString(R.string.all_tracks)
            val playlist = Playlist(ALL_TRACKS_PLAYLIST_ID, allTracksLabel)
            context.audioHelper.insertPlaylist(playlist)
            config.wasAllTracksPlaylistCreated = true
        }

        // avoid re-adding tracks that have been explicitly removed from 'All tracks' playlist
        val excludedFolders = config.excludedFolders
        val tracksRemovedFromAllTracks = config.tracksRemovedFromAllTracksPlaylist.map { it.toLong() }
        val tracksWithPlaylist = newTracks
            .filter { it.mediaStoreId !in tracksRemovedFromAllTracks && it.playListId == 0 && it.path.getParentPath() !in excludedFolders }
            .onEach { it.playListId = ALL_TRACKS_PLAYLIST_ID }
        RoomHelper(context).insertTracksWithPlaylist(tracksWithPlaylist as ArrayList<Track>)
    }

    private fun getTracksSync(): ArrayList<Track> {
        val tracks = arrayListOf<Track>()
        val uri = Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayListOf(
            Audio.Media._ID,
            Audio.Media.DURATION,
            Audio.Media.DATA,
            Audio.Media.TITLE,
            Audio.Media.ARTIST,
            Audio.Media.ALBUM,
            Audio.Media.ALBUM_ID,
            Audio.Media.ARTIST_ID,
            Audio.Media.TRACK,
            Audio.Media.YEAR,
            Audio.Media.DATE_ADDED,
            Audio.Media.BUCKET_DISPLAY_NAME,
            Audio.Media.GENRE,
            Audio.Media.GENRE_ID,
            Audio.Media.DISC_NUMBER
        )

        context.queryCursor(uri, projection.toTypedArray(), showErrors = true) { cursor ->
            val id = cursor.getLongValue(Audio.Media._ID)
            val title = cursor.getStringValue(Audio.Media.TITLE)
            val duration = cursor.getIntValue(Audio.Media.DURATION) / 1000
            var trackId = cursor.getStringValue(Audio.Media.TRACK)?.firstNumber()
                ?: cursor.getIntValueOrNull(Audio.Media.TRACK)
            val path = cursor.getStringValue(Audio.Media.DATA).orEmpty()
            val artist = cursor.getStringValue(Audio.Media.ARTIST) ?: MediaStore.UNKNOWN_STRING
            val folderName = cursor.getStringValue(Audio.Media.BUCKET_DISPLAY_NAME) ?: MediaStore.UNKNOWN_STRING

            val album = cursor.getStringValue(Audio.Media.ALBUM) ?: folderName
            val albumId = cursor.getLongValue(Audio.Media.ALBUM_ID)
            val artistId = cursor.getLongValue(Audio.Media.ARTIST_ID)
            val year = cursor.getIntValue(Audio.Media.YEAR)
            val dateAdded = cursor.getIntValue(Audio.Media.DATE_ADDED)
            val coverUri = ContentUris.withAppendedId(artworkUri, albumId)
            val coverArt = coverUri.toString()

            val genre = cursor.getStringValue(Audio.Media.GENRE).orEmpty()
            val genreId = cursor.getLongValue(Audio.Media.GENRE_ID)
            var discNumber = cursor.getStringValue(Audio.Media.DISC_NUMBER)?.firstNumber()

            if (trackId != null && trackId >= 1000) {
                // derive disc number from track number when possible
                if (discNumber == null) {
                    discNumber = trackId / 1000
                }

                trackId %= 1000
            }

            if (!title.isNullOrEmpty()) {
                val track = Track(
                    id = 0, mediaStoreId = id, title = title, artist = artist, path = path, duration = duration, album = album, genre = genre,
                    coverArt = coverArt, playListId = 0, trackId = trackId, discNumber = discNumber, folderName = folderName, albumId = albumId, artistId = artistId,
                    genreId = genreId, year = year, dateAdded = dateAdded, orderInPlaylist = 0
                )
                tracks.add(track)
            }
        }

        return tracks
    }

    private fun getArtistsSync(): ArrayList<Artist> {
        val artists = arrayListOf<Artist>()
        val uri = Audio.Artists.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            Audio.Artists._ID,
            Audio.Artists.ARTIST,
            Audio.Artists.NUMBER_OF_TRACKS,
            Audio.Artists.NUMBER_OF_ALBUMS
        )

        context.queryCursor(uri, projection, showErrors = true) { cursor ->
            val id = cursor.getLongValue(Audio.Artists._ID)
            val title = cursor.getStringValue(Audio.Artists.ARTIST) ?: MediaStore.UNKNOWN_STRING
            val albumCnt = cursor.getIntValue(Audio.Artists.NUMBER_OF_TRACKS)
            val trackCnt = cursor.getIntValue(Audio.Artists.NUMBER_OF_ALBUMS)
            val artist = Artist(id = id, title = title, albumCnt = albumCnt, trackCnt = trackCnt, albumArt = "")
            if (artist.albumCnt > 0 && artist.trackCnt > 0) {
                newArtists.add(artist)
            }
        }

        return artists
    }

    private fun getAlbumsSync(): ArrayList<Album> {
        val albums = arrayListOf<Album>()
        val uri = Audio.Albums.EXTERNAL_CONTENT_URI
        val projection = arrayListOf(
            Audio.Albums._ID,
            Audio.Albums.ARTIST,
            Audio.Albums.FIRST_YEAR,
            Audio.Albums.ALBUM,
            Audio.Albums.NUMBER_OF_SONGS,
            Audio.Albums.ARTIST_ID
        )

        context.queryCursor(uri, projection.toTypedArray(), null, null, showErrors = true) { cursor ->
            val id = cursor.getLongValue(Audio.Albums._ID)
            val artistName = cursor.getStringValue(Audio.Albums.ARTIST) ?: MediaStore.UNKNOWN_STRING
            val title = cursor.getStringValue(Audio.Albums.ALBUM) ?: MediaStore.UNKNOWN_STRING
            val coverArt = ContentUris.withAppendedId(artworkUri, id).toString()
            val year = cursor.getIntValue(Audio.Albums.FIRST_YEAR)
            val trackCnt = cursor.getIntValue(Audio.Albums.NUMBER_OF_SONGS)
            val artistId = cursor.getLongValue(Audio.Albums.ARTIST_ID)

            if (trackCnt > 0) {
                val album = Album(
                    id = id, artist = artistName, title = title, coverArt = coverArt, year = year, trackCnt = trackCnt, artistId = artistId, dateAdded = 0
                )
                albums.add(album)
            }
        }

        return albums
    }

    private fun getGenresSync(): ArrayList<Genre> {
        val genres = arrayListOf<Genre>()
        val uri = Audio.Genres.EXTERNAL_CONTENT_URI
        val projection = arrayListOf(Audio.Genres._ID, Audio.Genres.NAME)
        context.queryCursor(uri, projection.toTypedArray(), showErrors = true) { cursor ->
            val id = cursor.getLongValue(Audio.Genres._ID)
            val title = cursor.getStringValue(Audio.Genres.NAME)

            if (!title.isNullOrEmpty()) {
                val genre = Genre(id = id, title = title, trackCnt = 0, albumArt = "")
                genres.add(genre)
            }
        }

        return genres
    }

    private fun findSafAudioFiles(folder: DocumentFile, tracks: ArrayList<Track>) {
        folder.listFiles().forEach { file ->
            if (file.isDirectory) {
                findSafAudioFiles(file, tracks)
            } else if (file.isFile && isSafAudioFile(file)) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, file.uri)
                    val uri = file.uri.toString()
                    val title = retriever.extractMetadata(METADATA_KEY_TITLE)
                        ?: file.name?.substringBeforeLast('.')
                        ?: uri
                    val artist = retriever.extractMetadata(METADATA_KEY_ARTIST)
                        ?: retriever.extractMetadata(METADATA_KEY_ALBUMARTIST)
                        ?: MediaStore.UNKNOWN_STRING
                    val album = retriever.extractMetadata(METADATA_KEY_ALBUM)
                        ?: (folder.name ?: MediaStore.UNKNOWN_STRING)
                    val genre = retriever.extractMetadata(METADATA_KEY_GENRE).orEmpty()
                    val duration = retriever.extractMetadata(METADATA_KEY_DURATION)
                        ?.toLongOrNull()
                        ?.div(1000)
                        ?.toInt() ?: 0
                    val trackNumber = retriever.extractMetadata(METADATA_KEY_CD_TRACK_NUMBER)?.firstNumber()
                    val discNumber = retriever.extractMetadata(METADATA_KEY_DISC_NUMBER)?.firstNumber()
                    val year = retriever.extractMetadata(METADATA_KEY_YEAR)?.toIntOrNull() ?: 0
                    val dateAdded = (file.lastModified() / 1000L).toInt()

                    tracks.add(
                        Track(
                            id = 0,
                            mediaStoreId = 0,
                            title = title,
                            artist = artist,
                            path = uri,
                            duration = duration,
                            album = album,
                            genre = genre,
                            coverArt = "",
                            playListId = 0,
                            trackId = trackNumber,
                            discNumber = discNumber,
                            folderName = folder.name.orEmpty(),
                            albumId = 0,
                            artistId = 0,
                            genreId = 0,
                            year = year,
                            dateAdded = dateAdded,
                            orderInPlaylist = 0,
                            flags = FLAG_SAF_CACHE
                        )
                    )
                } catch (_: Exception) {
                } finally {
                    retriever.release()
                }
            }
        }
    }

    private fun isSafAudioFile(file: DocumentFile): Boolean {
        val mime = file.type?.lowercase(Locale.ROOT).orEmpty()
        val name = file.name?.lowercase(Locale.ROOT).orEmpty()
        return mime.startsWith("audio/") ||
            name.endsWith(".mp3") ||
            name.endsWith(".m4a") ||
            name.endsWith(".aac") ||
            name.endsWith(".flac") ||
            name.endsWith(".ogg") ||
            name.endsWith(".opus") ||
            name.endsWith(".wav") ||
            name.endsWith(".wma")
    }

    private fun stableSafId(value: String): Long {
        var hash = SAF_FNV_OFFSET
        value.toByteArray(Charsets.UTF_8).forEach { byte ->
            hash = hash xor (byte.toLong() and SAF_BYTE_MASK)
            hash *= SAF_FNV_PRIME
        }
        return if (hash == 0L) 1L else hash
    }

    private fun cleanupDatabase() {
        // remove invalid tracks
        val newTrackIds = newTracks.map { it.mediaStoreId } as ArrayList<Long>
        val newTrackPaths = newTracks.map { it.path } as ArrayList<String>
        val invalidTracks = context.audioHelper.getAllTracks().filter { it.mediaStoreId !in newTrackIds || it.path !in newTrackPaths }
        context.audioHelper.deleteTracks(invalidTracks)
        newTracks.removeAll(invalidTracks.toSet())

        // remove invalid albums
        val newAlbumIds = newAlbums.map { it.id }
        val invalidAlbums = context.audioHelper.getAllAlbums().filter { it.id !in newAlbumIds }.toMutableList()
        invalidAlbums += newAlbums.filter { album -> newTracks.none { it.albumId == album.id } }
        context.audioHelper.deleteAlbums(invalidAlbums)
        newAlbums.removeAll(invalidAlbums.toSet())

        // remove invalid artists
        val newArtistIds = newArtists.map { it.id }
        val invalidArtists = context.audioHelper.getAllArtists().filter { it.id !in newArtistIds }.toMutableList()
        for (artist in newArtists) {
            val artistId = artist.id
            val albumsByArtist = newAlbums.filter { it.artistId == artistId }
            if (albumsByArtist.isEmpty()) {
                invalidArtists.add(artist)
                continue
            }

            // update album, track counts
            val albumCnt = albumsByArtist.size
            val trackCnt = albumsByArtist.sumOf { it.trackCnt }
            if (trackCnt != artist.trackCnt || albumCnt != artist.albumCnt) {
                context.audioHelper.deleteArtist(artistId)
                val updated = artist.copy(trackCnt = trackCnt, albumCnt = albumCnt)
                context.audioHelper.insertArtists(listOf(updated))
            }
        }

        context.audioHelper.deleteArtists(invalidArtists)

        // remove invalid genres
        val newGenreIds = newGenres.map { it.id }
        val invalidGenres = context.audioHelper.getAllGenres().filter { it.id !in newGenreIds }.toMutableList()
        invalidGenres += newGenres.filter { genre -> newTracks.none { it.genreId == genre.id } }
        context.audioHelper.deleteGenres(invalidGenres)
    }

    private fun maybeShowScanProgress(pathBeingScanned: String = "", progress: Int = 0, max: Int = 0) {
        if (!showProgress) {
            return
        }

        if (notificationHandler == null) {
            notificationHandler = Handler(Looper.getMainLooper())
        }

        if (notificationHelper == null) {
            notificationHelper = NotificationHelper.createInstance(context)
        }

        // avoid showing notification for a short duration
        val delayNotification = pathBeingScanned.isEmpty()
        if (delayNotification) {
            notificationHandler?.postDelayed({
                val notification = notificationHelper!!.createMediaScannerNotification(pathBeingScanned, progress, max)
                notificationHelper!!.notify(SCANNER_NOTIFICATION_ID, notification)
            }, SCANNER_NOTIFICATION_DELAY)
        } else {
            if (System.currentTimeMillis() - lastProgressUpdateMs > 100L) {
                lastProgressUpdateMs = System.currentTimeMillis()
                val notification = notificationHelper!!.createMediaScannerNotification(pathBeingScanned, progress, max)
                notificationHelper!!.notify(SCANNER_NOTIFICATION_ID, notification)
            }
        }
    }

    private fun hideScanProgress() {
        if (showProgress) {
            notificationHandler?.removeCallbacksAndMessages(null)
            notificationHandler = null
            context.notificationManager.cancel(SCANNER_NOTIFICATION_ID)
        }
    }

    private fun String?.firstNumber(): Int? =
        this?.trim()
            ?.substringBefore('/')
            ?.takeWhile { it.isDigit() }
            ?.toIntOrNull()
            ?.takeIf { it > 0 }

    companion object {
        private const val SCANNER_NOTIFICATION_ID = 43
        private const val SCANNER_NOTIFICATION_DELAY = 1500L
        private const val SAF_FNV_OFFSET = -3750763034362895579L
        private const val SAF_FNV_PRIME = 1099511628211L
        private const val SAF_BYTE_MASK = 0xffL
        private var instance: SimpleMediaScanner? = null

        fun getInstance(app: Application): SimpleMediaScanner {
            return if (instance != null) {
                instance!!
            } else {
                instance = SimpleMediaScanner(app)
                instance!!
            }
        }
    }
}
