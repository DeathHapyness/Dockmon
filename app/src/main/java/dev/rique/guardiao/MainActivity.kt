package dev.rique.guardiao

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import dev.rique.guardiao.face.FaceView
import dev.rique.guardiao.kiosk.Kiosk
import dev.rique.guardiao.mood.MoodEngine
import dev.rique.guardiao.music.AlbumGridView
import dev.rique.guardiao.music.AlbumsResult
import dev.rique.guardiao.music.PlayResult
import dev.rique.guardiao.music.MusicPoller
import dev.rique.guardiao.music.MusicView
import dev.rique.guardiao.server.EventDetector
import dev.rique.guardiao.server.ServerPoller
import dev.rique.guardiao.settings.Settings
import dev.rique.guardiao.settings.SettingsActivity
import dev.rique.guardiao.panel.History
import dev.rique.guardiao.panel.PanelView
import dev.rique.guardiao.power.BatteryBadge
import dev.rique.guardiao.power.PhoneBattery
import dev.rique.guardiao.server.Problem
import dev.rique.guardiao.ui.PagerLayout
import dev.rique.guardiao.ui.Theme
import dev.rique.guardiao.ui.Themes
import java.util.Random

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var settings: Settings
    private lateinit var face: FaceView
    private lateinit var pages: PagerLayout
    private lateinit var panel: PanelView
    private val cpuHistory = History(PanelView.HISTORY_SIZE)
    private lateinit var poller: ServerPoller
    private lateinit var music: MusicView
    private lateinit var musicPoller: MusicPoller
    private lateinit var albums: AlbumGridView
    private val detector = EventDetector()
    private val mood = MoodEngine(Random())
    private var lastTouchMs = 0L
    private var musicSinceMs = 0L
    private lateinit var badge: BatteryBadge
    private var battery: PhoneBattery? = null
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onBattery(PhoneBattery.from(intent))
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            face.update(mood.state(problems(now), now))
            if (pages.page != PAGE_FACE && now - lastTouchMs > RETURN_MS) pages.showPage(PAGE_FACE)
            handler.postDelayed(this, 100)
        }
    }

    private val openSettings = Runnable { startActivity(Intent(this, SettingsActivity::class.java)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(getSharedPreferences("guardiao", MODE_PRIVATE))
        settings.detectorState?.let { runCatching { detector.importState(it) } }
        detector.thresholds = settings.thresholds()

        face = FaceView(this)
        face.onTap = { x, y ->
            val now = System.currentTimeMillis()
            mood.onTouch(x, y, now)
            face.update(mood.state(problems(now), now))
        }
        music = MusicView(this)
        musicPoller = MusicPoller(settings) { r, cover ->
            music.show(r, cover)
        }
        musicPoller.onNeighbors = { prev, next -> music.showNeighbors(prev, next) }
        music.onControl = { musicPoller.control(it) }
        albums = AlbumGridView(this).apply {
            visibility = View.GONE
            onClose = { closeAlbums() }
            onOpenAlbum = { album ->
                musicPoller.loadTracks(album.uri) { list ->
                    if (list == null) albums.showMessage("sem internet") else albums.showTracks(album, list)
                }
            }
            onPlay = { album, track ->
                musicPoller.playAlbum(album.uri, track?.uri)
                closeAlbums()
            }
        }
        music.onSwipeUp = { openAlbums() }
        panel = PanelView(this)
        panel.onThemePicked = {
            settings.theme = it.id
            applyTheme(it)
        }
        applyTheme(Themes.byId(settings.theme))
        pages = PagerLayout(this, listOf(panel, face, music), PAGE_FACE)
        pages.onPageChanged = { page ->
            val now = System.currentTimeMillis()
            lastTouchMs = now
            if (page == PAGE_MUSIC) {
                musicSinceMs = now
                startMusic()
            } else {
                closeAlbums(animate = false)
                if (musicSinceMs > 0) mood.onBackFromMusic(now - musicSinceMs, now)
                musicSinceMs = 0
                stopMusic()
            }
        }
        readToken(intent)
        badge = BatteryBadge(this)
        setContentView(FrameLayout(this).apply {
            addView(pages)
            addView(albums)
            addView(badge)
        })

        poller = ServerPoller(settings, detector) { events, snapshot ->
            if (events.isNotEmpty()) mood.onEvents(events, System.currentTimeMillis())
            snapshot?.let { cpuHistory.add(it.cpuPercent.toFloat()) }
            panel.show(snapshot, settings.thresholds(), cpuHistory.values())
        }
    }

    override fun onStart() {
        super.onStart()
        poller.start()
        onBattery(registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(PhoneBattery::from))
        if (pages.page == PAGE_MUSIC) startMusic()
        handler.post(tick)
    }

    override fun onResume() {
        super.onResume()
        Kiosk.apply(this, brightness())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readToken(intent)
    }

    private fun openAlbums() {
        if (albums.visibility == View.VISIBLE) return
        albums.showLoading()
        albums.visibility = View.VISIBLE
        albums.translationY = pages.height.toFloat()
        albums.animate().translationY(0f).setDuration(250).start()
        musicPoller.loadAlbums(
            onAlbums = { r ->
                when (r) {
                    is AlbumsResult.Ok -> albums.showAlbums(r.albums)
                    is AlbumsResult.Failed -> albums.showMessage(
                        if (r.error == PlayResult.AuthError) "refaça o login do Spotify" else "sem internet",
                    )
                }
            },
            onCover = { uri, bmp -> albums.setCover(uri, bmp) },
        )
    }

    private fun closeAlbums(animate: Boolean = true) {
        if (albums.visibility != View.VISIBLE) return
        albums.animate().cancel()
        if (animate) {
            albums.animate().translationY(pages.height.toFloat()).setDuration(250)
                .withEndAction { albums.visibility = View.GONE }.start()
        } else {
            albums.visibility = View.GONE
        }
    }

    private fun startMusic() {
        musicPoller.start()
    }

    private fun stopMusic() {
        musicPoller.stop()
    }

    private fun problems(now: Long): List<Problem> =
        (battery?.problems().orEmpty() + detector.problems(now)).sortedByDescending { it.severity }

    private fun brightness() =
        if (battery?.hot == true) minOf(settings.brightness, PhoneBattery.COOL_DOWN_BRIGHTNESS) else settings.brightness

    private fun onBattery(b: PhoneBattery?) {
        val wasHot = battery?.hot == true
        battery = b
        badge.battery = b
        panel.battery = b
        if ((b?.hot == true) != wasHot) Kiosk.apply(this, brightness())
    }

    private fun applyTheme(t: Theme) {
        face.theme = t
        music.theme = t
        albums.theme = t
        panel.theme = t
    }

    private fun readToken(intent: Intent?) {
        intent?.getStringExtra(EXTRA_REFRESH_TOKEN)?.let { settings.spotifyRefreshToken = it }
    }

    override fun onStop() {
        runCatching { unregisterReceiver(batteryReceiver) }
        poller.stop()
        closeAlbums(animate = false)
        stopMusic()
        handler.removeCallbacks(tick)
        handler.removeCallbacks(openSettings)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Kiosk.apply(this, brightness())
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (pages.page == PAGE_MUSIC && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            lastTouchMs = System.currentTimeMillis()
            musicPoller.volumeStep(if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) VOLUME_STEP else -VOLUME_STEP)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Back does nothing on a dedicated device")
    override fun onBackPressed() {}

    @SuppressLint("ClickableViewAccessibility")
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastTouchMs = System.currentTimeMillis()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                if (inCorner(ev)) handler.postDelayed(openSettings, CORNER_HOLD_MS)
            MotionEvent.ACTION_MOVE ->
                if (!inCorner(ev)) handler.removeCallbacks(openSettings)
            MotionEvent.ACTION_POINTER_DOWN -> handler.removeCallbacks(openSettings)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> handler.removeCallbacks(openSettings)
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun inCorner(ev: MotionEvent): Boolean {
        val metrics = resources.displayMetrics
        val size = minOf(metrics.widthPixels, metrics.heightPixels) * CORNER_FRACTION
        return ev.x < size && ev.y < size
    }

    private companion object {
        const val RETURN_MS = 60_000L
        const val VOLUME_STEP = 5
        const val PAGE_FACE = 1
        const val PAGE_MUSIC = 2
        const val EXTRA_REFRESH_TOKEN = "spotifyRefreshToken"
        const val CORNER_FRACTION = 0.3f
        const val CORNER_HOLD_MS = 2_000L
    }
}
