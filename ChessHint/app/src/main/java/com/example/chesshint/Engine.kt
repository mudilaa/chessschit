package com.example.chesshint

import java.io.*

/** Обёртка над UCI-процессом Stockfish. */
class Engine(bin: File) {
    private val p = ProcessBuilder(bin.absolutePath).redirectErrorStream(true).start()
    private val w = BufferedWriter(OutputStreamWriter(p.outputStream))
    private val r = BufferedReader(InputStreamReader(p.inputStream))

    init {
        send("uci"); waitFor("uciok")
        send("setoption name Threads value 2")
        send("setoption name Hash value 64")
        send("isready"); waitFor("readyok")
    }

    private fun send(s: String) { w.write(s + "\n"); w.flush() }

    private fun waitFor(prefix: String): String? {
        while (true) {
            val l = r.readLine() ?: return null
            if (l.startsWith(prefix)) return l
        }
    }

    @Synchronized
    fun best(fen: String, ms: Int): String? {
        send("position fen $fen")
        send("go movetime $ms")
        val l = waitFor("bestmove") ?: return null
        val m = l.split(" ").getOrNull(1)
        return if (m == null || m == "(none)" || m.length < 4) null else m
    }

    fun close() {
        try { send("quit") } catch (e: Exception) { }
        p.destroy()
    }
}
