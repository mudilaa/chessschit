package com.example.chesshint

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.DisplayMetrics
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import java.io.File
import kotlin.concurrent.thread

class OverlayService : Service() {
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var vd: VirtualDisplay? = null
    private var bgThread: HandlerThread? = null
    private val lock = Any()
    private var held: Image? = null
    private var view: ArrowView? = null
    private var engine: Engine? = null
    @Volatile private var running = false
    private val ui = Handler(Looper.getMainLooper())
    private var sw = 0
    private var sh = 0

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY
        startFg()
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>("data")
        val code = intent.getIntExtra("code", 0)
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        running = true

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        sw = dm.widthPixels; sh = dm.heightPixels

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(code, data)
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { ui.post { stopSelf() } }
        }, ui)

        val bt = HandlerThread("cap"); bt.start(); bgThread = bt
        val rd = ImageReader.newInstance(sw, sh, PixelFormat.RGBA_8888, 3)
        reader = rd
        rd.setOnImageAvailableListener({ r ->
            synchronized(lock) {
                val img = try { r.acquireLatestImage() } catch (e: Exception) { null }
                if (img != null) { held?.close(); held = img }
            }
        }, Handler(bt.looper))
        vd = mp.createVirtualDisplay("cap", sw, sh, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, rd.surface, null, null)

        val v = ArrowView(this); view = v
        wm.addView(v, ArrowView.params())
        thread(name = "worker") { work() }
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("ch", "Chess Hint", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "ch")
            .setContentTitle("Chess Hint работает")
            .setSmallIcon(android.R.drawable.ic_menu_view).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, 32) // 32 = FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        else startForeground(1, n)
    }

    private fun toast(s: String) { ui.post { Toast.makeText(this, s, Toast.LENGTH_LONG).show() } }

    private fun frameRect(): RectF {
        val p = getSharedPreferences("cfg", MODE_PRIVATE)
        val size = p.getInt("size", sw).coerceIn(80, minOf(sw, sh))
        val top = p.getInt("top", 0).coerceIn(0, (sh - size).coerceAtLeast(0))
        val left = (sw - size) / 2
        return RectF(left.toFloat(), top.toFloat(), (left + size).toFloat(), (top + size).toFloat())
    }

    private fun screenBitmap(): Bitmap? {
        return synchronized(lock) {
            val img = held ?: return null
            val pl = img.planes[0]
            val pad = (pl.rowStride - pl.pixelStride * sw) / pl.pixelStride
            val b = Bitmap.createBitmap(sw + pad, sh, Bitmap.Config.ARGB_8888)
            pl.buffer.rewind()
            b.copyPixelsFromBuffer(pl.buffer)
            Bitmap.createBitmap(b, 0, 0, sw, sh).also { b.recycle() }
        }
    }

    private fun board(screen: Bitmap, fr: RectF): Bitmap? {
        val left = fr.left.toInt().coerceIn(0, screen.width - 1)
        val top = fr.top.toInt().coerceIn(0, screen.height - 1)
        val right = fr.right.toInt().coerceIn(left + 1, screen.width)
        val bottom = fr.bottom.toInt().coerceIn(top + 1, screen.height)
        return Bitmap.createBitmap(screen, left, top, right - left, bottom - top)
    }

    private fun work() {
        val p = getSharedPreferences("cfg", MODE_PRIVATE)
        val color = p.getString("color", "white")!!
        val turn = if (color == "white") "w" else "b"
        try { engine = Engine(EngineManager.binary(this)) }
        catch (e: Exception) { toast("Stockfish не запустился: ${e.message}"); ui.post { stopSelf() }; return }

        Thread.sleep(1200)
        val initialScreen = screenBitmap()
        if (initialScreen == null) { toast("Нет кадра с экрана"); ui.post { stopSelf() }; return }
        val detectedRect = if (p.getBoolean("auto_board", true)) BoardReader.findBoard(initialScreen) else null
        val fr = detectedRect ?: frameRect()
        if (detectedRect == null && p.getBoolean("auto_board", true)) {
            toast("Автопоиск доски не сработал — использую ручную область")
        }
        initialScreen.recycle()
        ui.post { view?.set(null, fr) }
        Thread.sleep(1500)
        ui.post { view?.set(null, null) }

        val manualMode = p.getBoolean("manual_fen_enabled", false)
        val manualPosition = p.getString("manual_fen", "")?.trim().orEmpty()
        if (manualMode && !BoardReader.isValidFen(manualPosition)) {
            toast("Некорректный FEN")
            ui.post { stopSelf() }
            return
        }

        var templates: Map<Char, BooleanArray>? = null
        if (!manualMode) {
            val cf = File(filesDir, "calib.txt")
            templates = if (p.getBoolean("recal", false)) null else BoardReader.load(cf)
            if (templates == null) {
                toast("Поставь стартовую позицию — калибровка через 6 сек")
                ui.post { view?.set(null, fr) }
                Thread.sleep(6000)
                ui.post { view?.set(null, null) }
                Thread.sleep(400)
                val full = screenBitmap()
                val image = if (full == null) null else board(full, fr).also { full.recycle() }
                if (image == null) { toast("Нет кадра с доской"); ui.post { stopSelf() }; return }
                val calibrated = BoardReader.calibrate(image, color)
                templates = calibrated
                image.recycle()
                BoardReader.save(cf, calibrated)
                p.edit().putBoolean("recal", false).apply()
                toast("Калибровка готова")
            }
        }
        val t = templates ?: emptyMap()

        fun xy(sq: String): Pair<Float, Float> {
            val f = sq[0] - 'a'; val r = sq[1] - '1'
            val col = if (color == "white") f else 7 - f
            val row = if (color == "white") 7 - r else r
            val cs = fr.width() / 8f
            return (fr.left + (col + 0.5f) * cs) to (fr.top + (row + 0.5f) * cs)
        }

        if (manualMode) {
            val move = engine?.best(manualPosition, 800)
            if (move != null) {
                val from = xy(move.substring(0, 2)); val to = xy(move.substring(2, 4))
                ui.post { view?.set(floatArrayOf(from.first, from.second, to.first, to.second), null) }
                while (running) Thread.sleep(700)
                return
            }
            toast("Stockfish не вернул ход для этого FEN")
            ui.post { stopSelf() }
            return
        }

        var shown = false
        var pending: String? = null
        var last: String? = null
        while (running) {
            if (shown) { ui.post { view?.visibility = View.INVISIBLE }; Thread.sleep(220) }
            val full = screenBitmap()
            val b = if (full == null) null else board(full, fr).also { full.recycle() }
            if (shown) ui.post { view?.visibility = View.VISIBLE }
            if (b != null) {
                val pl = BoardReader.recognize(b, t, color)
                b.recycle()
                if (BoardReader.sane(pl)) {
                    if (pl == pending) {
                        if (pl != last) {
                            val prev = last; last = pl
                            if (prev != null && BoardReader.userJustMoved(prev, pl, color)) {
                                ui.post { view?.set(null, null) }; shown = false
                            } else {
                                val fen = BoardReader.toFen(pl, turn)
                                p.edit().putString("detected_fen", fen).apply()
                                val mv = engine?.best(fen, 500)
                                if (mv != null) {
                                    val a = xy(mv.substring(0, 2)); val d = xy(mv.substring(2, 4))
                                    val arr = floatArrayOf(a.first, a.second, d.first, d.second)
                                    ui.post { view?.set(arr, null) }; shown = true
                                } else { ui.post { view?.set(null, null) }; shown = false }
                            }
                        }
                    } else pending = pl
                }
            }
            Thread.sleep(700)
        }
    }

    override fun onDestroy() {
        running = false
        try { view?.let { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it) } } catch (e: Exception) { }
        try { vd?.release() } catch (e: Exception) { }
        try { projection?.stop() } catch (e: Exception) { }
        synchronized(lock) { held?.close(); held = null }
        try { reader?.close() } catch (e: Exception) { }
        engine?.close()
        bgThread?.quitSafely()
        super.onDestroy()
    }
}
