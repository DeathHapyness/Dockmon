package dev.rique.guardiao.music

import dev.rique.guardiao.settings.Settings
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class SpotifyApi(private val settings: Settings) {
    private var accessToken: String? = null

    fun current(): PlayResult {
        val r = call("GET", "me/player/currently-playing") ?: return PlayResult.NetError
        return SpotifyParser.nowPlaying(r.first, r.second)
    }

    fun play() = control("PUT", "me/player/play")
    fun pause() = control("PUT", "me/player/pause")
    fun next() = control("POST", "me/player/next")
    fun previous() = control("POST", "me/player/previous")

    fun recentAlbums(): AlbumsResult {
        val r = call("GET", "me/player/recently-played?limit=50") ?: return AlbumsResult.Failed(PlayResult.NetError)
        return SpotifyParser.recentAlbums(r.first, r.second)
    }

    fun nextTrack(): Neighbor? {
        val r = call("GET", "me/player/queue") ?: return null
        return SpotifyParser.nextTrack(r.first, r.second)
    }

    fun previousTrack(currentId: String): Neighbor? {
        val r = call("GET", "me/player/recently-played?limit=10") ?: return null
        return SpotifyParser.previousTrack(r.first, r.second, currentId)
    }

    fun albumTracks(albumUri: String): List<AlbumTrack>? {
        val id = albumUri.substringAfterLast(':')
        val r = call("GET", "albums/${Pkce.enc(id)}/tracks?limit=50") ?: return null
        return SpotifyParser.albumTracks(r.first, r.second)
    }

    /** Plays the album from the start, or from [trackUri] when given. */
    fun playAlbum(uri: String, trackUri: String? = null): PlayResult? {
        val body = JSONObject().put("context_uri", uri)
        if (trackUri != null) body.put("offset", JSONObject().put("uri", trackUri))
        return control("PUT", "me/player/play", body.toString())
    }

    fun volume(): Int? {
        val r = call("GET", "me/player") ?: return null
        return SpotifyParser.volume(r.first, r.second)
    }

    fun setVolume(percent: Int) = control("PUT", "me/player/volume?volume_percent=${percent.coerceIn(0, 100)}")

    private fun control(method: String, path: String, body: String? = null): PlayResult? {
        val r = call(method, path, body) ?: return PlayResult.NetError
        return SpotifyParser.control(r.first)
    }

    private fun call(method: String, path: String, body: String? = null): Pair<Int, String?>? {
        if (accessToken == null && !refresh()) return 401 to null
        var r = request(method, path, body) ?: return null
        if (r.first == 401 && refresh()) r = request(method, path, body) ?: return null
        return r
    }

    private fun request(method: String, path: String, body: String?): Pair<Int, String?>? = http(method, "https://api.spotify.com/v1/$path") {
        setRequestProperty("Authorization", "Bearer $accessToken")
        if (method != "GET") {
            doOutput = true
            val bytes = body?.toByteArray() ?: ByteArray(0)
            if (body != null) setRequestProperty("Content-Type", "application/json")
            setFixedLengthStreamingMode(bytes.size)
            if (bytes.isNotEmpty()) outputStream.use { it.write(bytes) }
        }
    }

    private fun refresh(): Boolean {
        val token = settings.spotifyRefreshToken ?: return false
        val clientId = settings.spotifyClientId ?: return false
        val form = "grant_type=refresh_token&refresh_token=${Pkce.enc(token)}&client_id=${Pkce.enc(clientId)}"
        val r = http("POST", "https://accounts.spotify.com/api/token") {
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            outputStream.use { it.write(form.toByteArray()) }
        } ?: return false
        if (r.first != 200 || r.second == null) return false
        return try {
            val o = JSONObject(r.second!!)
            accessToken = o.getString("access_token")
            o.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { settings.spotifyRefreshToken = it }
            true
        } catch (e: JSONException) {
            false
        }
    }

    private fun http(method: String, url: String, setup: HttpURLConnection.() -> Unit): Pair<Int, String?>? {
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: IOException) {
            return null
        }
        return try {
            conn.requestMethod = method
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.setup()
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            code to stream?.bufferedReader()?.use { it.readText() }?.takeIf { it.isNotEmpty() }
        } catch (e: IOException) {
            null
        } finally {
            conn.disconnect()
        }
    }
}
