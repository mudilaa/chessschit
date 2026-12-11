package com.example.chesshint

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** Скачивает официальный Stockfish 19 для Android с GitHub. */
object EngineManager {
    private const val STOCKFISH_TAG = "sf_19"
    fun binary(ctx: Context) = File(ctx.filesDir, "stockfish")
    fun isInstalled(ctx: Context) =
        binary(ctx).let { it.exists() && it.length() > 1_000_000 } &&
            ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getString("sf_tag", null) == STOCKFISH_TAG

    private fun open(url: String): InputStream {
        val c = URL(url).openConnection()
        c.setRequestProperty("User-Agent", "ChessHint")
        c.connectTimeout = 15000; c.readTimeout = 60000
        return c.getInputStream()
    }

    private fun isBin(name: String): Boolean {
        val f = name.substringAfterLast('/')
        return f.startsWith("stockfish", ignoreCase = true) && !f.contains('.')
    }

    fun download(ctx: Context, onStatus: (String) -> Unit) {
        onStatus("Проверяю Stockfish 19…")
        val json = JSONObject(open("https://api.github.com/repos/official-stockfish/Stockfish/releases/tags/$STOCKFISH_TAG")
            .bufferedReader().readText())
        val tag = json.getString("tag_name")
        if (tag != STOCKFISH_TAG) throw IOException("Ожидался $STOCKFISH_TAG, получен $tag")
        val assets = json.getJSONArray("assets")
        var url: String? = null
        var name = ""
        val all = ArrayList<String>()
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val n = a.getString("name"); all.add(n)
            val ok = n == "stockfish-android-arm64-universal.tar.gz" ||
                n == "stockfish-android-armv7-neon.tar.gz"
            if (ok && (url == null || n.contains("arm64"))) {
                url = a.getString("browser_download_url"); name = n
            }
        }
        if (url == null) throw IOException("В релизе $tag нет Android-сборки arm64. Файлы: $all")

        onStatus("Скачиваю $tag…")
        val tmp = File(ctx.cacheDir, name)
        open(url).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }

        onStatus("Распаковываю…")
        val out = binary(ctx)
        var found = false
        if (name.endsWith(".zip")) {
            ZipInputStream(tmp.inputStream()).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    if (!e.isDirectory && isBin(e.name)) { out.outputStream().use { z.copyTo(it) }; found = true; break }
                    e = z.nextEntry
                }
            }
        } else {
            var ins: InputStream = tmp.inputStream().buffered()
            if (name.endsWith(".gz")) ins = GZIPInputStream(ins)
            TarArchiveInputStream(ins).use { t ->
                var e = t.nextTarEntry
                while (e != null) {
                    if (e.isFile && e.size > 1_000_000 && isBin(e.name)) { out.outputStream().use { t.copyTo(it) }; found = true; break }
                    e = t.nextTarEntry
                }
            }
        }
        tmp.delete()
        if (!found) throw IOException("Не нашёл бинарник внутри $name")
        out.setExecutable(true, false)
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putString("sf_tag", tag).apply()
        onStatus("Готово: $tag")
    }
}
