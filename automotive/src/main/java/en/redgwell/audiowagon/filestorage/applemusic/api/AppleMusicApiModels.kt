/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.applemusic.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

const val APPLE_MUSIC_STORAGE_ID = "APPLE_MUSIC"

/**
 * Top-level response wrapper for Apple Music API responses.
 */
@Serializable
data class AppleMusicResponse<T>(
    val data: List<T> = emptyList(),
    val next: String? = null
)

@Serializable
data class AppleMusicSearchResponse(
    val results: AppleMusicSearchResults = AppleMusicSearchResults()
)

@Serializable
data class AppleMusicSearchResults(
    val songs: AppleMusicResponse<AppleMusicSong>? = null,
    val albums: AppleMusicResponse<AppleMusicAlbum>? = null,
    val artists: AppleMusicResponse<AppleMusicArtist>? = null
)

// --- Song ---

@Serializable
data class AppleMusicSong(
    val id: String,
    val type: String = "songs",
    val attributes: AppleMusicSongAttributes? = null,
    val relationships: AppleMusicSongRelationships? = null
)

@Serializable
data class AppleMusicSongAttributes(
    val name: String = "",
    @SerialName("artistName") val artistName: String = "",
    @SerialName("albumName") val albumName: String = "",
    @SerialName("durationInMillis") val durationInMillis: Long = 0,
    @SerialName("trackNumber") val trackNumber: Int = 0,
    @SerialName("discNumber") val discNumber: Int = 0,
    @SerialName("releaseDate") val releaseDate: String? = null,
    val artwork: AppleMusicArtwork? = null,
    @SerialName("genreNames") val genreNames: List<String> = emptyList(),
    @SerialName("composerName") val composerName: String? = null
)

@Serializable
data class AppleMusicSongRelationships(
    val albums: AppleMusicResponse<AppleMusicAlbum>? = null,
    val artists: AppleMusicResponse<AppleMusicArtist>? = null
)

// --- Album ---

@Serializable
data class AppleMusicAlbum(
    val id: String,
    val type: String = "albums",
    val attributes: AppleMusicAlbumAttributes? = null,
    val relationships: AppleMusicAlbumRelationships? = null
)

@Serializable
data class AppleMusicAlbumAttributes(
    val name: String = "",
    @SerialName("artistName") val artistName: String = "",
    @SerialName("trackCount") val trackCount: Int = 0,
    @SerialName("releaseDate") val releaseDate: String? = null,
    val artwork: AppleMusicArtwork? = null,
    @SerialName("genreNames") val genreNames: List<String> = emptyList(),
    @SerialName("isCompilation") val isCompilation: Boolean = false,
    @SerialName("isSingle") val isSingle: Boolean = false
)

@Serializable
data class AppleMusicAlbumRelationships(
    val tracks: AppleMusicResponse<AppleMusicSong>? = null,
    val artists: AppleMusicResponse<AppleMusicArtist>? = null
)

// --- Artist ---

@Serializable
data class AppleMusicArtist(
    val id: String,
    val type: String = "artists",
    val attributes: AppleMusicArtistAttributes? = null,
    val relationships: AppleMusicArtistRelationships? = null
)

@Serializable
data class AppleMusicArtistAttributes(
    val name: String = "",
    @SerialName("genreNames") val genreNames: List<String> = emptyList(),
    val artwork: AppleMusicArtwork? = null
)

@Serializable
data class AppleMusicArtistRelationships(
    val albums: AppleMusicResponse<AppleMusicAlbum>? = null
)

// --- Playlist ---

@Serializable
data class AppleMusicPlaylist(
    val id: String,
    val type: String = "playlists",
    val attributes: AppleMusicPlaylistAttributes? = null,
    val relationships: AppleMusicPlaylistRelationships? = null
)

@Serializable
data class AppleMusicPlaylistAttributes(
    val name: String = "",
    val description: AppleMusicEditorialNotes? = null,
    val artwork: AppleMusicArtwork? = null,
    @SerialName("lastModifiedDate") val lastModifiedDate: String? = null
)

@Serializable
data class AppleMusicPlaylistRelationships(
    val tracks: AppleMusicResponse<AppleMusicSong>? = null
)

// --- Common ---

@Serializable
data class AppleMusicArtwork(
    val url: String = "",
    val width: Int? = null,
    val height: Int? = null
) {
    fun getUrl(width: Int = 300, height: Int = 300): String {
        return url.replace("{w}", width.toString()).replace("{h}", height.toString())
    }
}

@Serializable
data class AppleMusicEditorialNotes(
    val standard: String? = null,
    val short: String? = null
)

// --- Library (user's personal library has slightly different shapes) ---

@Serializable
data class AppleMusicLibrarySong(
    val id: String,
    val type: String = "library-songs",
    val attributes: AppleMusicLibrarySongAttributes? = null
)

@Serializable
data class AppleMusicLibrarySongAttributes(
    val name: String = "",
    @SerialName("artistName") val artistName: String = "",
    @SerialName("albumName") val albumName: String = "",
    @SerialName("durationInMillis") val durationInMillis: Long = 0,
    @SerialName("trackNumber") val trackNumber: Int = 0,
    @SerialName("discNumber") val discNumber: Int = 0,
    val artwork: AppleMusicArtwork? = null,
    @SerialName("playParams") val playParams: AppleMusicPlayParams? = null
)

@Serializable
data class AppleMusicLibraryAlbum(
    val id: String,
    val type: String = "library-albums",
    val attributes: AppleMusicLibraryAlbumAttributes? = null
)

@Serializable
data class AppleMusicLibraryAlbumAttributes(
    val name: String = "",
    @SerialName("artistName") val artistName: String = "",
    @SerialName("trackCount") val trackCount: Int = 0,
    val artwork: AppleMusicArtwork? = null
)

@Serializable
data class AppleMusicLibraryArtist(
    val id: String,
    val type: String = "library-artists",
    val attributes: AppleMusicLibraryArtistAttributes? = null
)

@Serializable
data class AppleMusicLibraryArtistAttributes(
    val name: String = ""
)

@Serializable
data class AppleMusicPlayParams(
    val id: String? = null,
    val kind: String? = null,
    @SerialName("catalogId") val catalogId: String? = null
)
