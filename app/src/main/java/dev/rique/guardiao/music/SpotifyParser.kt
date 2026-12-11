package dev.rique.guardiao.music

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class NowPlaying(val title: String, val artist: String, val coverUrl: String?, val isPlaying: Boolean, val id: String = "")

data class AlbumTrack(val uri: String, val name: String, val number: Int)

/** A track shown on the previous/next cards. */
data class Neighbor(val id: String, val title: String, val artist: String, val coverUrl: String?)

data class Album(val uri: String, val name: String, val coverUrl: String?, val artist: String = "")

sealed class AlbumsResult {
    data class Ok(val albums: List<Album>) : AlbumsResult()
    data class Failed(val error: PlayResult) : AlbumsResult()
}

sealed class PlayResult {
    data class Playing(val np: NowPlaying) : PlayResult()
    data object Nothing : PlayResult()
    data object NoDevice : PlayResult()
    data object AuthError : PlayResult()
    data object NetError : PlayResult()
}

object SpotifyParser {
    const val MAX_ALBUMS = 20

    fun nowPlaying(code: Int, body: String?): PlayResult = when {
        code == 204 -> PlayResult.Nothing
        code == 401 -> PlayResult.AuthError
        code != 200 || body == null -> PlayResult.NetError
        else -> try {
            val o = JSONObject(body)
            val item = o.optJSONObject("item")
            if (item == null) PlayResult.Nothing
            else {
                PlayResult.Playing(
                    NowPlaying(item.getString("name"), artists(item), cover(item), o.optBoolean("is_playing"), item.optString("id")),
                )
            }
        } catch (e: JSONException) {
            PlayResult.NetError
        }
    }

    fun albumTracks(code: Int, body: String?): List<AlbumTrack>? {
        if (code != 200 || body == null) return null
        return try {
            val items = JSONObject(body).optJSONArray("items") ?: return emptyList()
            (0 until items.length()).mapNotNull { i ->
                val t = items.optJSONObject(i) ?: return@mapNotNull null
                val uri = t.optString("uri").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                AlbumTrack(uri, t.optString("name"), t.optInt("track_number", i + 1))
            }
        } catch (e: JSONException) {
            null
        }
    }

    /** First track of the queue, i.e. what plays next. */
    fun nextTrack(code: Int, body: String?): Neighbor? {
        if (code != 200 || body == null) return null
        return try {
            JSONObject(body).optJSONArray("queue")?.optJSONObject(0)?.let(::neighbor)
        } catch (e: JSONException) {
            null
        }
    }

    /** Most recent played track that is not [currentId]. */
    fun previousTrack(code: Int, body: String?, currentId: String): Neighbor? {
        if (code != 200 || body == null) return null
        return try {
            val items = JSONObject(body).optJSONArray("items") ?: return null
            (0 until items.length()).asSequence()
                .mapNotNull { items.optJSONObject(it)?.optJSONObject("track") }
                .firstOrNull { it.optString("id") != currentId }
                ?.let(::neighbor)
        } catch (e: JSONException) {
            null
        }
    }

    private fun neighbor(t: JSONObject) =
        Neighbor(t.optString("id"), t.optString("name"), artists(t), bestImage(t.optJSONObject("album")?.optJSONArray("images"), 64))

    private fun artists(item: JSONObject): String {
        val a = item.optJSONArray("artists")
        return (0 until (a?.length() ?: 0)).joinToString(", ") { a!!.getJSONObject(it).getString("name") }
    }

    /** Full albums (no singles or compilations) of the recently played tracks, most recent first, without repeats. */
    fun recentAlbums(code: Int, body: String?, limit: Int = MAX_ALBUMS): AlbumsResult = when {
        code == 401 || code == 403 -> AlbumsResult.Failed(PlayResult.AuthError)
        code != 200 || body == null -> AlbumsResult.Failed(PlayResult.NetError)
        else -> try {
            val items = JSONObject(body).optJSONArray("items")
            val seen = LinkedHashMap<String, Album>()
            for (i in 0 until (items?.length() ?: 0)) {
                val album = items!!.getJSONObject(i).optJSONObject("track")?.optJSONObject("album") ?: continue
                if (album.optString("album_type", "album") != "album") continue
                val uri = album.optString("uri").takeIf { it.isNotEmpty() } ?: continue
                if (uri !in seen) seen[uri] = Album(uri, album.optString("name"), bestImage(album.optJSONArray("images")), artists(album))
                if (seen.size >= limit) break
            }
            AlbumsResult.Ok(seen.values.toList())
        } catch (e: JSONException) {
            AlbumsResult.Failed(PlayResult.NetError)
        }
    }

    fun volume(code: Int, body: String?): Int? {
        if (code != 200 || body == null) return null
        return try {
            JSONObject(body).optJSONObject("device")?.takeIf { !it.isNull("volume_percent") }?.getInt("volume_percent")
        } catch (e: JSONException) {
            null
        }
    }

    fun control(code: Int): PlayResult? = when {
        code in 200..299 -> null
        code == 404 -> PlayResult.NoDevice
        code == 401 -> PlayResult.AuthError
        else -> PlayResult.NetError
    }

    private fun cover(item: JSONObject): String? = bestImage(item.optJSONObject("album")?.optJSONArray("images"))

    private fun bestImage(images: JSONArray?, target: Int = 300): String? {
        if (images == null) return null
        var best: String? = null
        var bestDiff = Int.MAX_VALUE
        for (i in 0 until images.length()) {
            val img = images.getJSONObject(i)
            val diff = kotlin.math.abs(img.optInt("width", 0) - target)
            if (diff < bestDiff) {
                bestDiff = diff
                best = img.getString("url")
            }
        }
        return best
    }
}
