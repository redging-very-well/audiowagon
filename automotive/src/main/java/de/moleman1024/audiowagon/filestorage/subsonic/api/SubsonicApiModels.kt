/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package de.moleman1024.audiowagon.filestorage.subsonic.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Data models for the OpenSubsonic (Navidrome) REST API.
 * See https://opensubsonic.netlify.app/docs/endpoints/
 *
 * The Subsonic API wraps all responses in a <subsonic-response> element.
 * When using JSON format (&f=json), it becomes a JSON wrapper.
 */

@Serializable
data class SubsonicResponse<T>(
    @SerialName("subsonic-response")
    val subsonicResponse: SubsonicResponseBody<T>
)

@Serializable
data class SubsonicResponseBody<T>(
    val status: String = "",
    val version: String = "",
    val type: String = "",
    val serverVersion: String = "",
    val openSubsonic: Boolean = false,
    // Different endpoints populate different fields:
    val artists: ArtistsContainer? = null,
    val artist: ArtistWithAlbums? = null,
    val album: AlbumWithSongs? = null,
    val albumList2: AlbumList2Container? = null,
    val searchResult3: SearchResult3? = null,
    val error: SubsonicError? = null
)

@Serializable
data class SubsonicError(
    val code: Int = 0,
    val message: String = ""
)

// --- Artists ---

@Serializable
data class ArtistsContainer(
    val index: List<ArtistIndex> = emptyList()
)

@Serializable
data class ArtistIndex(
    val name: String = "",
    val artist: List<SubsonicArtist> = emptyList()
)

@Serializable
data class SubsonicArtist(
    val id: String = "",
    val name: String = "",
    val albumCount: Int = 0,
    val coverArt: String? = null,
    val artistImageUrl: String? = null
)

// --- Albums ---

@Serializable
data class AlbumList2Container(
    val album: List<SubsonicAlbum> = emptyList()
)

@Serializable
data class SubsonicAlbum(
    val id: String = "",
    val name: String = "",
    val artist: String = "",
    val artistId: String = "",
    val coverArt: String? = null,
    val songCount: Int = 0,
    val duration: Int = 0,
    val year: Int = 0,
    val genre: String = "",
    val created: String = ""
)

@Serializable
data class ArtistWithAlbums(
    val id: String = "",
    val name: String = "",
    val albumCount: Int = 0,
    val album: List<SubsonicAlbum> = emptyList()
)

// --- Songs ---

@Serializable
data class AlbumWithSongs(
    val id: String = "",
    val name: String = "",
    val artist: String = "",
    val artistId: String = "",
    val coverArt: String? = null,
    val songCount: Int = 0,
    val duration: Int = 0,
    val year: Int = 0,
    val genre: String = "",
    val song: List<SubsonicSong> = emptyList()
)

@Serializable
data class SubsonicSong(
    val id: String = "",
    val title: String = "",
    val album: String = "",
    val artist: String = "",
    val albumId: String = "",
    val artistId: String = "",
    val track: Int = 0,
    val year: Int = 0,
    val genre: String = "",
    val coverArt: String? = null,
    val size: Long = 0,
    val contentType: String = "",
    val suffix: String = "",
    val duration: Int = 0,
    val bitRate: Int = 0,
    val path: String = "",
    val discNumber: Int = 1,
    val created: String = "",
    val type: String = "music"
)

// --- Search ---

@Serializable
data class SearchResult3(
    val artist: List<SubsonicArtist> = emptyList(),
    val album: List<SubsonicAlbum> = emptyList(),
    val song: List<SubsonicSong> = emptyList()
)
