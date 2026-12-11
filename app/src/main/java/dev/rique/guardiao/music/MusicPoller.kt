package dev.rique.guardiao.music

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import dev.rique.guardiao.settings.Settings
import java.io.IOException
import java.net.URL

class NeighborCard(val track: Neighbor, val cover: Bitmap?)

class MusicPoller(settings: Settings, private val onResult: (PlayResult, Bitmap?) -> Unit) {
    private val api = SpotifyApi(settings)
    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var worker: Handler? = null
    private var coverUrl: String? = null
    private var cover: Bitmap? = null
    private var volume: Int? = null
    private var neighborsFor: String? = null
    var onNeighbors: ((NeighborCard?, NeighborCard?) -> Unit)? = null

    private val poll = object : Runnable {
        override fun run() {
            fetch()
            worker?.postDelayed(this, INTERVAL_MS)
        }
    }

    fun start() {
        if (thread != null) return
        val t = HandlerThread("spotify").also { it.start() }
        thread = t
        worker = Handler(t.looper).also { it.post(poll) }
    }

    fun stop() {
        worker?.removeCallbacksAndMessages(null)
        thread?.quitSafely()
        thread = null
        worker = null
        volume = null
        neighborsFor = null
    }

    fun control(action: String) {
        val w = worker ?: return
        w.removeCallbacks(poll)
        w.post {
            val error = when (action) {
                "play" -> api.play()
                "pause" -> api.pause()
                "next" -> api.next()
                else -> api.previous()
            }
            if (error != null) main.post { onResult(error, cover) }
        }
        w.postDelayed(poll, 400)
    }

    fun loadAlbums(onAlbums: (AlbumsResult) -> Unit, onCover: (String, Bitmap) -> Unit) {
        val w = worker ?: return
        w.post {
            val r = api.recentAlbums()
            main.post { onAlbums(r) }
            if (r is AlbumsResult.Ok) {
                for (a in r.albums) {
                    val bmp = a.coverUrl?.let(::download) ?: continue
                    main.post { onCover(a.uri, bmp) }
                }
            }
        }
    }

    fun loadTracks(albumUri: String, onTracks: (List<AlbumTrack>?) -> Unit) {
        val w = worker ?: return
        w.post {
            val r = api.albumTracks(albumUri)
            main.post { onTracks(r) }
        }
    }

    fun playAlbum(uri: String, trackUri: String? = null) {
        val w = worker ?: return
        w.removeCallbacks(poll)
        w.post { api.playAlbum(uri, trackUri)?.let { error -> main.post { onResult(error, cover) } } }
        w.postDelayed(poll, 800)
    }

    /** Moves the PC volume by [delta] points; rapid presses are merged into one request. */
    fun volumeStep(delta: Int) {
        val w = worker ?: return
        w.post {
            val current = volume ?: api.volume() ?: return@post
            volume = (current + delta).coerceIn(0, 100)
            w.removeCallbacks(sendVolume)
            w.postDelayed(sendVolume, VOLUME_DEBOUNCE_MS)
        }
    }

    private val sendVolume = Runnable {
        val v = volume ?: return@Runnable
        val error = api.setVolume(v)
        if (error != null) {
            volume = null
            main.post { onResult(error, cover) }
        }
    }

    private fun fetch() {
        val r = api.current()
        val url = (r as? PlayResult.Playing)?.np?.coverUrl
        if (url != coverUrl) {
            coverUrl = url
            cover = url?.let(::download)
        }
        val bmp = cover
        main.post { onResult(r, bmp) }
        (r as? PlayResult.Playing)?.np?.takeIf { it.id.isNotEmpty() }?.let(::fetchNeighbors)
    }

    private fun fetchNeighbors(np: NowPlaying) {
        if (np.id == neighborsFor) return
        val prev = api.previousTrack(np.id)
        val next = api.nextTrack()
        if (prev == null && next == null) return
        neighborsFor = np.id
        val p = prev?.let { NeighborCard(it, it.coverUrl?.let(::download)) }
        val n = next?.let { NeighborCard(it, it.coverUrl?.let(::download)) }
        main.post { onNeighbors?.invoke(p, n) }
    }

    private fun download(url: String): Bitmap? = try {
        URL(url).openStream().use { BitmapFactory.decodeStream(it) }
    } catch (e: IOException) {
        null
    }

    private companion object {
        const val INTERVAL_MS = 3_000L
        const val VOLUME_DEBOUNCE_MS = 250L
    }
}
