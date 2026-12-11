package com.example.chesshint

import android.graphics.Bitmap
import android.graphics.RectF
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Распознавание доски по картинке: калибровка по стартовой позиции + сравнение силуэтов. */
object BoardReader {
    const val S = 32
    private val START = "rnbqkbnrpppppppp" + ".".repeat(32) + "PPPPPPPPRNBQKBNR"
    private val PIECES = "pnbrqkPNBRQK"

    /**
     * Finds a square 8x8 checker pattern in a screen capture. Sampling is done
     * on a reduced image so detection can run once without delaying analysis.
     */
    fun findBoard(screen: Bitmap): RectF? {
        val scale = min(1f, 480f / max(screen.width, screen.height))
        val width = max(1, (screen.width * scale).toInt())
        val height = max(1, (screen.height * scale).toInt())
        val small = Bitmap.createScaledBitmap(screen, width, height, true)
        val pixels = IntArray(width * height)
        small.getPixels(pixels, 0, width, 0, 0, width, height)
        if (small !== screen) small.recycle()

        fun luminance(x: Int, y: Int): Float {
            val color = pixels[y * width + x]
            return (((color shr 16) and 255) * 0.299f) +
                (((color shr 8) and 255) * 0.587f) +
                ((color and 255) * 0.114f)
        }

        val minSize = max(96, min(width, height) * 55 / 100)
        val maxSize = min(width, height)
        val sizeStep = max(3, min(width, height) / 80)
        var bestScore = 0f
        var best: RectF? = null

        for (size in minSize..maxSize step sizeStep) {
            val positionStep = max(3, size / 24)
            for (top in 0..(height - size) step positionStep) {
                for (left in 0..(width - size) step positionStep) {
                    var even = 0f
                    var odd = 0f
                    var evenCount = 0
                    var oddCount = 0
                    val samples = FloatArray(64)
                    for (row in 0..7) for (col in 0..7) {
                        val cell = size / 8f
                        val x1 = left + ((col + 0.28f) * cell).toInt()
                        val x2 = left + ((col + 0.72f) * cell).toInt()
                        val y1 = top + ((row + 0.28f) * cell).toInt()
                        val y2 = top + ((row + 0.72f) * cell).toInt()
                        val value = (luminance(x1, y1) + luminance(x2, y1) +
                            luminance(x1, y2) + luminance(x2, y2)) / 4f
                        samples[row * 8 + col] = value
                        if ((row + col) % 2 == 0) {
                            even += value
                            evenCount++
                        } else {
                            odd += value
                            oddCount++
                        }
                    }
                    val evenMean = even / evenCount
                    val oddMean = odd / oddCount
                    val contrast = abs(evenMean - oddMean)
                    if (contrast < 18f) continue

                    var variance = 0f
                    for (row in 0..7) for (col in 0..7) {
                        val mean = if ((row + col) % 2 == 0) evenMean else oddMean
                        variance += (samples[row * 8 + col] - mean) * (samples[row * 8 + col] - mean)
                    }
                    val score = contrast / (kotlin.math.sqrt(variance / 64f) + 4f)
                    if (score > bestScore) {
                        bestScore = score
                        val factor = 1f / scale
                        best = RectF(left * factor, top * factor, (left + size) * factor, (top + size) * factor)
                    }
                }
            }
        }
        return best?.takeIf { bestScore >= 1.1f }
    }

    /** Силуэт фигуры в клетке: пиксели, отличающиеся от цвета клетки (подсветка клеток не мешает). */
    fun mask(board: Bitmap, r: Int, c: Int): BooleanArray {
        val w = board.width / 8; val h = board.height / 8
        val cell = Bitmap.createBitmap(board, c * w, r * h, w, h)
        val sm = Bitmap.createScaledBitmap(cell, S, S, true)
        val px = IntArray(S * S); sm.getPixels(px, 0, S, 0, 0, S, S)
        val br = ArrayList<Int>(); val bg = ArrayList<Int>(); val bb = ArrayList<Int>()
        for (i in 0 until S) for (j in intArrayOf(0, S - 1)) {
            for (idx in intArrayOf(j * S + i, i * S + j)) {
                val p = px[idx]
                br.add((p shr 16) and 255); bg.add((p shr 8) and 255); bb.add(p and 255)
            }
        }
        br.sort(); bg.sort(); bb.sort()
        val mr = br[br.size / 2]; val mg = bg[bg.size / 2]; val mb = bb[bb.size / 2]
        val m = BooleanArray(S * S)
        for (y in 3 until S - 3) for (x in 3 until S - 3) {
            val p = px[y * S + x]
            val d = abs(((p shr 16) and 255) - mr) + abs(((p shr 8) and 255) - mg) + abs((p and 255) - mb)
            m[y * S + x] = d > 60
        }
        return m
    }

    fun calibrate(board: Bitmap, color: String): Map<Char, BooleanArray> {
        val layout = if (color == "white") START else START.reversed()
        val t = HashMap<Char, BooleanArray>()
        for (r in 0 until 8) for (c in 0 until 8) {
            val ch = layout[r * 8 + c]
            if (ch != '.' && ch !in t) t[ch] = mask(board, r, c)
        }
        return t
    }

    /** Возвращает расстановку фигур в формате FEN (первое поле). */
    fun recognize(board: Bitmap, t: Map<Char, BooleanArray>, color: String): String {
        val grid = Array(8) { CharArray(8) { '.' } }
        for (r in 0 until 8) for (c in 0 until 8) {
            val m = mask(board, r, c)
            if (m.count { it } < S * S * 6 / 100) continue
            var best = '.'; var bs = 0.0
            for ((k, tm) in t) {
                var i = 0; var u = 0
                for (n in m.indices) { if (m[n] && tm[n]) i++; if (m[n] || tm[n]) u++ }
                val s = if (u == 0) 0.0 else i.toDouble() / u
                if (s > bs) { bs = s; best = k }
            }
            if (bs > 0.35) grid[r][c] = best
        }
        val rows = if (color == "white") grid.map { String(it) }
                   else grid.reversed().map { String(it.reversedArray()) }
        return rows.joinToString("/") { row ->
            var out = ""; var n = 0
            for (ch in row) { if (ch == '.') n++ else { if (n > 0) out += n; out += ch; n = 0 } }
            if (n > 0) out += n
            out
        }
    }

    fun sane(p: String) = p.count { it == 'K' } == 1 && p.count { it == 'k' } == 1

    fun toFen(placement: String, activeColor: String): String {
        val rows = placement.split('/')
        if (rows.size != 8) return "$placement $activeColor - - 0 1"
        val expanded = rows.map { row ->
            buildString {
                row.forEach { ch ->
                    if (ch.isDigit()) repeat(ch.digitToInt()) { append('.') } else append(ch)
                }
            }
        }
        if (expanded.any { it.length != 8 }) return "$placement $activeColor - - 0 1"
        val rights = buildString {
            if (expanded[7][4] == 'K' && expanded[7][7] == 'R') append('K')
            if (expanded[7][4] == 'K' && expanded[7][0] == 'R') append('Q')
            if (expanded[0][4] == 'k' && expanded[0][7] == 'r') append('k')
            if (expanded[0][4] == 'k' && expanded[0][0] == 'r') append('q')
        }.ifEmpty { "-" }
        return "$placement $activeColor $rights - 0 1"
    }

    fun isValidFen(fen: String): Boolean {
        val fields = fen.trim().split(Regex("\\s+"))
        if (fields.size != 6 || fields[1] !in setOf("w", "b")) return false
        val rows = fields[0].split('/')
        if (rows.size != 8) return false
        var whiteKings = 0
        var blackKings = 0
        for (row in rows) {
            var files = 0
            for (ch in row) {
                when {
                    ch in '1'..'8' -> files += ch.digitToInt()
                    ch in PIECES -> {
                        files++
                        if (ch == 'K') whiteKings++
                        if (ch == 'k') blackKings++
                    }
                    else -> return false
                }
            }
            if (files != 8) return false
        }
        if (whiteKings != 1 || blackKings != 1) return false
        if (fields[2] != "-" && (fields[2].any { it !in "KQkq" } ||
                fields[2].toSet().size != fields[2].length)) return false
        if (fields[3] != "-" && !fields[3].matches(Regex("[a-h][36]"))) return false
        return fields[4].toIntOrNull()?.let { it >= 0 } == true &&
            fields[5].toIntOrNull()?.let { it >= 1 } == true
    }

    private fun expand(p: String): String {
        val sb = StringBuilder()
        for (ch in p) { if (ch == '/') continue; if (ch.isDigit()) repeat(ch - '0') { sb.append('.') } else sb.append(ch) }
        return sb.toString()
    }

    /** true, если между позициями ходил ты (значит, сейчас ход соперника). */
    fun userJustMoved(prev: String, cur: String, color: String): Boolean {
        val a = expand(prev); val b = expand(cur)
        if (a.length != 64 || b.length != 64) return false
        val mine: (Char) -> Boolean = { if (color == "white") it.isUpperCase() else it.isLowerCase() }
        val vac = (0 until 64).filter { a[it] != '.' && b[it] == '.' }.map { a[it] }
        return vac.isNotEmpty() && vac.all(mine)
    }

    fun save(f: File, t: Map<Char, BooleanArray>) =
        f.writeText(t.entries.joinToString("\n") { (k, v) -> "$k:" + v.joinToString("") { if (it) "1" else "0" } })

    fun load(f: File): Map<Char, BooleanArray>? {
        if (!f.exists()) return null
        return try {
            val m = f.readLines().filter { it.length > 2 }
                .associate { l -> l[0] to BooleanArray(S * S) { i -> l[2 + i] == '1' } }
            if (m.size == 12) m else null
        } catch (e: Exception) { null }
    }
}
