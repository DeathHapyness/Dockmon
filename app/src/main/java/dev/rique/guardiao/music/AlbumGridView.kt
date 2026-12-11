package dev.rique.guardiao.music

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import dev.rique.guardiao.ui.Theme
import dev.rique.guardiao.ui.Themes
import kotlin.math.abs

/**
 * Recently played albums as a grid. Tapping an album opens its track list;
 * tapping a track (or "TOCAR") plays it. Pulling down at the top goes back
 * (track list -> grid -> closed).
 */
class AlbumGridView(context: Context) : View(context) {
    var onOpenAlbum: ((Album) -> Unit)? = null
    var onPlay: ((Album, AlbumTrack?) -> Unit)? = null
    var onClose: (() -> Unit)? = null
    var theme: Theme = Themes.all[0]
        set(v) {
            field = v
            accent.color = v.core
            invalidate()
        }

    private var albums: List<Album> = emptyList()
    private var detail: Album? = null
    private var tracks: List<AlbumTrack> = emptyList()
    private var message: String? = "carregando..."
    private val covers = HashMap<String, Pair<Bitmap, Paint>>()
    private var scroll = 0f
    private var gridScroll = 0f

    private val dp = resources.displayMetrics.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val background = 0xFF07070A.toInt()
    private val backgroundPaint = Paint().apply { color = background }
    private val placeholder = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF16161B.toInt() }
    private val accent = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chevron = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 3 * dp
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val divider = Paint().apply { color = 0x22FFFFFF }
    private val headerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = sp(18f); isFakeBoldText = true }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = sp(14f); isFakeBoldText = true }
    private val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); textSize = sp(12f) }
    private val trackPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = sp(16f) }
    private val numberPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); textSize = sp(14f) }
    private val buttonText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF07070A.toInt(); textSize = sp(13f); isFakeBoldText = true; textAlign = Paint.Align.CENTER
    }
    private val messagePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); textSize = sp(16f); textAlign = Paint.Align.CENTER }
    private val rect = RectF()
    private val matrix = Matrix()
    private val chevronPath = Path()

    private val cols get() = (width / (140 * dp)).toInt().coerceIn(3, 6)
    private val pad get() = 12 * dp
    private val gap get() = 10 * dp
    private val headerH get() = 56 * dp
    private val labelH get() = 46 * dp
    private val trackH get() = 52 * dp
    private val cell get() = (width - 2 * pad - (cols - 1) * gap) / cols
    private val rowH get() = cell + labelH + gap
    private val backW get() = 52 * dp
    private val playW get() = 96 * dp

    init {
        theme = Themes.all[0]
    }

    fun showLoading() {
        albums = emptyList()
        detail = null
        tracks = emptyList()
        covers.clear()
        message = "carregando..."
        scroll = 0f
        invalidate()
    }

    fun showAlbums(list: List<Album>) {
        albums = list
        message = if (list.isEmpty()) NO_ALBUMS else null
        scroll = 0f
        invalidate()
    }

    fun showTracks(album: Album, list: List<AlbumTrack>) {
        if (detail?.uri != album.uri) return
        tracks = list
        message = if (list.isEmpty()) "sem faixas" else null
        scroll = 0f
        invalidate()
    }

    fun showMessage(text: String) {
        if (detail == null) albums = emptyList() else tracks = emptyList()
        message = text
        invalidate()
    }

    fun setCover(uri: String, bmp: Bitmap) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        covers[uri] = bmp to paint
        invalidate()
    }

    private fun openDetail(album: Album) {
        gridScroll = scroll
        detail = album
        tracks = emptyList()
        message = "carregando..."
        scroll = 0f
        invalidate()
        onOpenAlbum?.invoke(album)
    }

    private fun backToGrid() {
        detail = null
        tracks = emptyList()
        message = if (albums.isEmpty()) NO_ALBUMS else null
        scroll = gridScroll
        invalidate()
    }

    private fun maxScroll(): Float {
        val content = if (detail != null) tracks.size * trackH else ((albums.size + cols - 1) / cols) * rowH
        return (headerH + content + pad - height).coerceAtLeast(0f)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(background)
        val w = width.toFloat()
        val album = detail
        if (album == null) drawGrid(canvas) else drawTracks(canvas, album)
        message?.let { canvas.drawText(it, w / 2, height / 2f, messagePaint) }

        canvas.drawRect(0f, 0f, w, headerH, backgroundPaint)
        if (album == null) {
            rect.set(w / 2 - 20 * dp, 8 * dp, w / 2 + 20 * dp, 12 * dp)
            canvas.drawRoundRect(rect, 2 * dp, 2 * dp, accent)
            canvas.drawText("ouvidos há pouco", pad, headerH * 0.74f, headerPaint)
        } else {
            drawDetailHeader(canvas, album)
        }
    }

    private fun drawGrid(canvas: Canvas) {
        val r = 10 * dp
        val c = cell
        albums.forEachIndexed { i, album ->
            val x = pad + (i % cols) * (c + gap)
            val y = headerH + (i / cols) * rowH - scroll
            if (y + rowH < 0 || y > height) return@forEachIndexed
            drawCover(canvas, album.uri, x, y, c, r)
            val label = TextUtils.ellipsize(album.name, labelPaint, c, TextUtils.TruncateAt.END).toString()
            canvas.drawText(label, x, y + c + labelH * 0.45f, labelPaint)
            val artist = TextUtils.ellipsize(album.artist, artistPaint, c, TextUtils.TruncateAt.END).toString()
            canvas.drawText(artist, x, y + c + labelH * 0.85f, artistPaint)
        }
    }

    private fun drawCover(canvas: Canvas, uri: String, x: Float, y: Float, size: Float, radius: Float) {
        rect.set(x, y, x + size, y + size)
        val cover = covers[uri]
        if (cover != null) {
            matrix.setScale(size / cover.first.width, size / cover.first.height)
            matrix.postTranslate(x, y)
            cover.second.shader.setLocalMatrix(matrix)
            canvas.drawRoundRect(rect, radius, radius, cover.second)
        } else {
            canvas.drawRoundRect(rect, radius, radius, placeholder)
        }
    }

    private fun drawTracks(canvas: Canvas, album: Album) {
        val w = width.toFloat()
        val textX = pad + 44 * dp
        tracks.forEachIndexed { i, t ->
            val y = headerH + i * trackH - scroll
            if (y + trackH < 0 || y > height) return@forEachIndexed
            val base = y + trackH * 0.62f
            canvas.drawText(t.number.toString(), pad, base, numberPaint)
            canvas.drawText(TextUtils.ellipsize(t.name, trackPaint, w - textX - pad, TextUtils.TruncateAt.END).toString(), textX, base, trackPaint)
            canvas.drawRect(pad, y + trackH - 1, w - pad, y + trackH, divider)
        }
    }

    private fun drawDetailHeader(canvas: Canvas, album: Album) {
        val w = width.toFloat()
        val mid = headerH / 2
        chevronPath.rewind()
        chevronPath.moveTo(backW * 0.62f, mid - 10 * dp)
        chevronPath.lineTo(backW * 0.38f, mid)
        chevronPath.lineTo(backW * 0.62f, mid + 10 * dp)
        canvas.drawPath(chevronPath, chevron)

        val cover = 40 * dp
        drawCover(canvas, album.uri, backW, mid - cover / 2, cover, 6 * dp)
        val textX = backW + cover + 10 * dp
        val textW = w - playW - pad * 2 - textX
        canvas.drawText(TextUtils.ellipsize(album.name, labelPaint, textW, TextUtils.TruncateAt.END).toString(), textX, mid - 2 * dp, labelPaint)
        canvas.drawText(TextUtils.ellipsize(album.artist, artistPaint, textW, TextUtils.TruncateAt.END).toString(), textX, mid + 16 * dp, artistPaint)

        rect.set(w - pad - playW, mid - 18 * dp, w - pad, mid + 18 * dp)
        canvas.drawRoundRect(rect, 18 * dp, 18 * dp, accent)
        canvas.drawText("TOCAR", rect.centerX(), rect.centerY() + 5 * dp, buttonText)
    }

    private var downY = 0f
    private var lastY = 0f
    private var startScroll = 0f
    private var moved = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.y; lastY = e.y
                startScroll = scroll
                moved = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(e.y - downY) > slop) moved = true
                if (moved) {
                    scroll = (scroll - (e.y - lastY)).coerceIn(0f, maxScroll())
                    invalidate()
                }
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) pick(e.x, e.y)
                else if (startScroll == 0f && scroll == 0f && e.y - downY > 100 * dp) {
                    if (detail != null) backToGrid() else onClose?.invoke()
                }
            }
        }
        return true
    }

    private fun pick(x: Float, y: Float) {
        val album = detail
        if (album != null) {
            when {
                y < headerH && x < backW -> backToGrid()
                y < headerH && x > width - pad - playW -> onPlay?.invoke(album, null)
                y >= headerH -> tracks.getOrNull(((y + scroll - headerH) / trackH).toInt())?.let { onPlay?.invoke(album, it) }
            }
            return
        }
        val c = cell
        val col = ((x - pad) / (c + gap)).toInt()
        val row = ((y + scroll - headerH) / rowH).toInt()
        if (x < pad || y < headerH || col !in 0 until cols || row < 0) return
        val inCellX = (x - pad) - col * (c + gap)
        val inCellY = (y + scroll - headerH) - row * rowH
        if (inCellX > c || inCellY > c + labelH) return
        albums.getOrNull(row * cols + col)?.let(::openDetail)
    }

    private companion object {
        const val NO_ALBUMS = "nada tocado ainda"
    }
}
