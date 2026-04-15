/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.subsonic.api

import en.redgwell.audiowagon.filestorage.subsonic.SubsonicCredentialManager
import en.redgwell.audiowagon.filestorage.subsonic.TailscaleManager
import en.redgwell.audiowagon.log.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException
import java.security.MessageDigest

private const val TAG = "SubsonicApi"
private val logger = Logger

// Subsonic API constants
private const val API_VERSION = "1.16.1"
private const val CLIENT_NAME = "AudioWagon"

/**
 * HTTP client for the OpenSubsonic (Navidrome) REST API.
 * Routes all traffic through the embedded Tailscale network via [TailscaleManager].
 *
 * Authentication uses the token-based scheme:
 *   u=username, t=md5(password+salt), s=salt
 */
class SubsonicApiClient(
    private val credentialManager: SubsonicCredentialManager,
    private val tailscale: TailscaleManager
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private fun buildBaseUrl(): String {
        val serverUrl = credentialManager.getServerUrl().trimEnd('/')
        return "$serverUrl/rest"
    }

    private fun buildAuthParams(): String {
        val username = credentialManager.getUsername()
        val password = credentialManager.getPassword()
        val salt = generateSalt()
        val token = md5("$password$salt")
        return "u=$username&t=$token&s=$salt&v=$API_VERSION&c=$CLIENT_NAME&f=json"
    }

    private fun buildUrl(endpoint: String, extraParams: String = ""): String {
        val base = buildBaseUrl()
        val auth = buildAuthParams()
        val params = if (extraParams.isNotEmpty()) "&$extraParams" else ""
        return "$base/$endpoint?$auth$params"
    }

    // --- Connectivity ---

    suspend fun ping(): Boolean {
        return try {
            val url = buildUrl("ping")
            logger.debug(TAG, "Ping URL: $url")
            val response = tailscale.httpGet(url)
            val body = String(response)
            logger.debug(TAG, "Ping response: $body")
            // Navidrome returns: {"subsonic-response":{"status":"ok",...}}
            // Check for status ok with flexible whitespace
            body.contains("\"status\"") && body.contains("\"ok\"") && !body.contains("\"error\"")
        } catch (e: Exception) {
            logger.exception(TAG, "Ping failed", e)
            false
        }
    }

    // --- Artists ---

    suspend fun getArtists(): ArtistsContainer {
        val url = buildUrl("getArtists")
        val body = String(tailscale.httpGet(url))
        val response = parseResponse(body)
        return response.artists ?: throw IOException("No artists in response")
    }

    suspend fun getArtist(id: String): ArtistWithAlbums {
        val url = buildUrl("getArtist", "id=$id")
        val body = String(tailscale.httpGet(url))
        val response = parseResponse(body)
        return response.artist ?: throw IOException("No artist in response")
    }

    // --- Albums ---

    suspend fun getAlbumList(
        type: String = "alphabeticalByName",
        size: Int = 500,
        offset: Int = 0
    ): List<SubsonicAlbum> {
        val url = buildUrl("getAlbumList2", "type=$type&size=$size&offset=$offset")
        val body = String(tailscale.httpGet(url))
        val response = parseResponse(body)
        return response.albumList2?.album ?: emptyList()
    }

    suspend fun getAlbum(id: String): AlbumWithSongs {
        val url = buildUrl("getAlbum", "id=$id")
        val body = String(tailscale.httpGet(url))
        val response = parseResponse(body)
        return response.album ?: throw IOException("No album in response")
    }

    // --- Songs ---

    suspend fun getAllSongs(): List<SubsonicSong> {
        val allSongs = mutableListOf<SubsonicSong>()
        var offset = 0
        val pageSize = 500
        var hasMore = true

        while (hasMore) {
            val albums = getAlbumList(size = pageSize, offset = offset)
            if (albums.isEmpty()) {
                hasMore = false
                break
            }
            for (album in albums) {
                try {
                    val albumDetail = getAlbum(album.id)
                    allSongs.addAll(albumDetail.song)
                } catch (e: Exception) {
                    logger.exception(TAG, "Failed to get album ${album.id}", e)
                }
            }
            offset += pageSize
            if (albums.size < pageSize) hasMore = false
        }

        logger.debug(TAG, "Fetched ${allSongs.size} songs total")
        return allSongs
    }

    // --- Search ---

    suspend fun search(query: String): SearchResult3 {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val url = buildUrl("search3", "query=$encoded&songCount=50&albumCount=20&artistCount=20")
        val body = String(tailscale.httpGet(url))
        val response = parseResponse(body)
        return response.searchResult3 ?: SearchResult3()
    }

    // --- Streaming URLs ---

    /**
     * Returns the URL for streaming a song. The caller uses this with
     * TailscaleManager.httpGetRange() for MediaDataSource playback.
     */
    fun getStreamUrl(songId: String, format: String = "raw"): String {
        return buildUrl("stream", "id=$songId&format=$format")
    }

    /**
     * Returns the URL for cover art.
     */
    fun getCoverArtUrl(coverArtId: String, size: Int = 300): String {
        return buildUrl("getCoverArt", "id=$coverArtId&size=$size")
    }

    // --- Internal ---

    @Suppress("UNCHECKED_CAST")
    private fun parseResponse(body: String): SubsonicResponseBody<Any> {
        checkForError(body)
        // Parse with generic Any type — specific fields are nullable
        val wrapper: SubsonicResponse<Any> = json.decodeFromString(body)
        return wrapper.subsonicResponse
    }

    private fun checkForError(body: String) {
        if (body.contains("\"error\"")) {
            try {
                val wrapper: SubsonicResponse<Any> = json.decodeFromString(body)
                val error = wrapper.subsonicResponse.error
                if (error != null) {
                    throw SubsonicApiException(error.code, error.message)
                }
            } catch (e: SubsonicApiException) {
                throw e
            } catch (_: Exception) {
                // ignore parse errors, let the caller handle
            }
        }
    }

    private fun generateSalt(): String {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        return (1..12).map { chars.random() }.joinToString("")
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val digest = md.digest(input.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}

class SubsonicApiException(val code: Int, message: String) : IOException("Subsonic error $code: $message")
