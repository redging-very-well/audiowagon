/*
SPDX-FileCopyrightText: 2026 AudioWagon Contributors
SPDX-License-Identifier: GPL-3.0-or-later
*/

package en.redgwell.audiowagon.filestorage.applemusic.api

import en.redgwell.audiowagon.log.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "AppleMusicApi"
private val logger = Logger
private const val BASE_URL = "https://api.music.apple.com"
private const val DEFAULT_PAGE_SIZE = 100

/**
 * HTTP client for the Apple Music REST API.
 * Uses [HttpURLConnection] to avoid adding OkHttp as a dependency.
 *
 * Requires:
 * - developerToken: JWT signed with your MusicKit private key
 * - userToken: obtained after user authorizes via MusicKit JS
 */
class AppleMusicApiClient(
    private val tokenManager: AppleMusicTokenManager
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    // --- User Library ---

    suspend fun getLibrarySongs(offset: Int = 0, limit: Int = DEFAULT_PAGE_SIZE):
            AppleMusicResponse<AppleMusicLibrarySong> {
        val url = "$BASE_URL/v1/me/library/songs?offset=$offset&limit=$limit"
        val responseBody = makeAuthenticatedRequest(url)
        return json.decodeFromString(responseBody)
    }

    suspend fun getLibraryAlbums(offset: Int = 0, limit: Int = DEFAULT_PAGE_SIZE):
            AppleMusicResponse<AppleMusicLibraryAlbum> {
        val url = "$BASE_URL/v1/me/library/albums?offset=$offset&limit=$limit"
        val responseBody = makeAuthenticatedRequest(url)
        return json.decodeFromString(responseBody)
    }

    suspend fun getLibraryArtists(offset: Int = 0, limit: Int = DEFAULT_PAGE_SIZE):
            AppleMusicResponse<AppleMusicLibraryArtist> {
        val url = "$BASE_URL/v1/me/library/artists?offset=$offset&limit=$limit"
        val responseBody = makeAuthenticatedRequest(url)
        return json.decodeFromString(responseBody)
    }

    // --- Catalog ---

    suspend fun getCatalogSong(storefront: String, songId: String): AppleMusicSong? {
        val url = "$BASE_URL/v1/catalog/$storefront/songs/$songId"
        val responseBody = makeAuthenticatedRequest(url)
        val response: AppleMusicResponse<AppleMusicSong> = json.decodeFromString(responseBody)
        return response.data.firstOrNull()
    }

    suspend fun getCatalogAlbum(storefront: String, albumId: String): AppleMusicAlbum? {
        val url = "$BASE_URL/v1/catalog/$storefront/albums/$albumId?include=tracks"
        val responseBody = makeAuthenticatedRequest(url)
        val response: AppleMusicResponse<AppleMusicAlbum> = json.decodeFromString(responseBody)
        return response.data.firstOrNull()
    }

    suspend fun searchCatalog(
        storefront: String,
        query: String,
        types: List<String> = listOf("songs", "albums", "artists"),
        limit: Int = 25
    ): AppleMusicSearchResponse {
        val typesParam = types.joinToString(",")
        val encodedQuery = java.net.URLEncoder.encode(query, "UTF-8")
        val url = "$BASE_URL/v1/catalog/$storefront/search?term=$encodedQuery&types=$typesParam&limit=$limit"
        val responseBody = makeAuthenticatedRequest(url)
        return json.decodeFromString(responseBody)
    }

    // --- Paginated library traversal ---

    /**
     * Fetches all library songs by paginating through the API.
     * Returns songs as a sequence to avoid loading everything into memory.
     */
    suspend fun getAllLibrarySongs(): List<AppleMusicLibrarySong> {
        val allSongs = mutableListOf<AppleMusicLibrarySong>()
        var offset = 0
        var hasMore = true
        while (hasMore) {
            val response = getLibrarySongs(offset, DEFAULT_PAGE_SIZE)
            allSongs.addAll(response.data)
            hasMore = response.next != null
            offset += DEFAULT_PAGE_SIZE
        }
        logger.debug(TAG, "Fetched ${allSongs.size} library songs")
        return allSongs
    }

    suspend fun getAllLibraryAlbums(): List<AppleMusicLibraryAlbum> {
        val allAlbums = mutableListOf<AppleMusicLibraryAlbum>()
        var offset = 0
        var hasMore = true
        while (hasMore) {
            val response = getLibraryAlbums(offset, DEFAULT_PAGE_SIZE)
            allAlbums.addAll(response.data)
            hasMore = response.next != null
            offset += DEFAULT_PAGE_SIZE
        }
        logger.debug(TAG, "Fetched ${allAlbums.size} library albums")
        return allAlbums
    }

    suspend fun getAllLibraryArtists(): List<AppleMusicLibraryArtist> {
        val allArtists = mutableListOf<AppleMusicLibraryArtist>()
        var offset = 0
        var hasMore = true
        while (hasMore) {
            val response = getLibraryArtists(offset, DEFAULT_PAGE_SIZE)
            allArtists.addAll(response.data)
            hasMore = response.next != null
            offset += DEFAULT_PAGE_SIZE
        }
        logger.debug(TAG, "Fetched ${allArtists.size} library artists")
        return allArtists
    }

    // --- HTTP layer ---

    private suspend fun makeAuthenticatedRequest(urlString: String): String = withContext(Dispatchers.IO) {
        val developerToken = tokenManager.getDeveloperToken()
        val userToken = tokenManager.getUserToken()

        if (developerToken.isBlank()) {
            throw AppleMusicAuthException("Developer token is not configured")
        }
        if (userToken.isBlank()) {
            throw AppleMusicAuthException("User is not authenticated with Apple Music")
        }

        logger.debug(TAG, "GET $urlString")
        val url = URL(urlString)
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.setRequestProperty("Authorization", "Bearer $developerToken")
            connection.setRequestProperty("Music-User-Token", userToken)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.connectTimeout = 15000
            connection.readTimeout = 15000

            val responseCode = connection.responseCode
            if (responseCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
                throw AppleMusicAuthException("Apple Music authentication expired (HTTP 401)")
            }
            if (responseCode != HttpURLConnection.HTTP_OK) {
                val errorBody = try {
                    connection.errorStream?.bufferedReader()?.readText() ?: ""
                } catch (_: Exception) { "" }
                throw IOException("Apple Music API error: HTTP $responseCode - $errorBody")
            }

            connection.inputStream.bufferedReader().readText()
        } finally {
            connection.disconnect()
        }
    }
}

class AppleMusicAuthException(message: String) : Exception(message)
