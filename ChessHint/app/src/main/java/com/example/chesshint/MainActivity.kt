package com.example.chesshint

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.*
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var topE: EditText
    private lateinit var sizeE: EditText
    private lateinit var rbWhite: RadioButton
    private lateinit var recal: CheckBox
    private lateinit var autoBoard: CheckBox
    private lateinit var manualFen: CheckBox
    private lateinit var fenE: EditText
    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val dm = resources.displayMetrics
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(40), dp(20), dp(20))
        }
        fun label(t: String) = TextView(this).apply { text = t; setPadding(0, dp(12), 0, 0) }.also { root.addView(it) }
        fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }.also { root.addView(it) }

        root.addView(TextView(this).apply { text = "CHESS HINT"; textSize = 26f })
        status = TextView(this); root.addView(status)
        label("Режим тренировки")
        label("Используй приложение для разбора собственных партий и тренировочных позиций. Не запускай подсказки во время рейтинговой онлайн-игры.")
        btn("Скачать / обновить Stockfish") { downloadEngine() }

        label("Ты играешь:")
        val rg = RadioGroup(this)
        rbWhite = RadioButton(this).apply { text = "Белыми"; id = View.generateViewId() }
        val rbBlack = RadioButton(this).apply { text = "Чёрными"; id = View.generateViewId() }
        rg.addView(rbWhite); rg.addView(rbBlack); root.addView(rg)
        if (prefs.getString("color", "white") == "white") rbWhite.isChecked = true else rbBlack.isChecked = true

        autoBoard = CheckBox(this).apply {
            text = "Автоматически находить доску"
            isChecked = prefs.getBoolean("auto_board", true)
        }
        root.addView(autoBoard)
        label("Ручная область доски (если авто поиск не сработал): верхний край, px")
        topE = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(prefs.getInt("top", 400).toString()) }
        root.addView(topE)
        label("Ширина квадратной доски, px:")
        sizeE = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(prefs.getInt("size", dm.widthPixels).toString()) }
        root.addView(sizeE)
        btn("Проверить рамку доски (8 сек)") { showFrame() }

        label("FEN позиции (для ручной корректировки)")
        fenE = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 2
            maxLines = 3
            setText(prefs.getString("manual_fen", START_FEN))
        }
        root.addView(fenE)
        manualFen = CheckBox(this).apply {
            text = "Использовать этот FEN вместо распознавания"
            isChecked = prefs.getBoolean("manual_fen_enabled", false)
        }
        root.addView(manualFen)

        recal = CheckBox(this).apply { text = "Перекалибровать (нужна стартовая позиция)" }
        root.addView(recal)
        btn("▶  Запустить анализ позиции") { start() }
        btn("■  Остановить") { startService(Intent(this, OverlayService::class.java).setAction("STOP")) }

        setContentView(ScrollView(this).apply { addView(root) })
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (::fenE.isInitialized && !manualFen.isChecked) {
            prefs.getString("detected_fen", null)?.let { fenE.setText(it) }
        }
        if (::status.isInitialized) refresh()
    }

    private fun refresh() {
        status.text = if (EngineManager.isInstalled(this)) "Stockfish: ${prefs.getString("sf_tag", "?")} ✓" else "Stockfish не установлен"
    }

    private fun save() {
        val dm = resources.displayMetrics
        prefs.edit()
            .putString("color", if (rbWhite.isChecked) "white" else "black")
            .putInt("top", topE.text.toString().toIntOrNull() ?: 0)
            .putInt("size", sizeE.text.toString().toIntOrNull() ?: dm.widthPixels)
            .putBoolean("auto_board", autoBoard.isChecked)
            .putString("manual_fen", fenE.text.toString().trim())
            .putBoolean("manual_fen_enabled", manualFen.isChecked)
            .putBoolean("recal", recal.isChecked)
            .apply()
    }

    private fun downloadEngine() {
        status.text = "Подключаюсь…"
        thread {
            try {
                EngineManager.download(this) { m -> runOnUiThread { status.text = m } }
                runOnUiThread { refresh() }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Ошибка: ${e.message}" }
            }
        }
    }

    private fun needOverlay(): Boolean {
        if (Settings.canDrawOverlays(this)) return false
        Toast.makeText(this, "Разреши показ поверх других приложений", Toast.LENGTH_LONG).show()
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        return true
    }

    private fun showFrame() {
        if (needOverlay()) return
        save()
        val dm = resources.displayMetrics
        val size = (prefs.getInt("size", dm.widthPixels)).toFloat()
        val top = prefs.getInt("top", 0).toFloat()
        val left = (dm.widthPixels - size) / 2f
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val v = ArrowView(applicationContext).apply { set(null, RectF(left, top, left + size, top + size)) }
        wm.addView(v, ArrowView.params())
        Handler(Looper.getMainLooper()).postDelayed({ try { wm.removeView(v) } catch (e: Exception) { } }, 8000)
        moveTaskToBack(true)
    }

    private fun start() {
        if (!EngineManager.isInstalled(this)) { Toast.makeText(this, "Сначала скачай Stockfish", Toast.LENGTH_LONG).show(); return }
        if (manualFen.isChecked && !BoardReader.isValidFen(fenE.text.toString())) {
            Toast.makeText(this, "Проверь FEN: нужны корректные 6 полей и оба короля", Toast.LENGTH_LONG).show()
            return
        }
        if (needOverlay()) return
        save()
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), 1)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(rq: Int, rs: Int, d: Intent?) {
        super.onActivityResult(rq, rs, d)
        if (rq == 1 && rs == RESULT_OK && d != null) {
            val i = Intent(this, OverlayService::class.java).putExtra("code", rs).putExtra("data", d)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            moveTaskToBack(true)
        }
    }

    companion object {
        private const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    }
}
