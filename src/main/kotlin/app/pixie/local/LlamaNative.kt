package app.pixie.local

import java.io.File

/** Zugang zu llama.cpp (native/pixie_llama.cpp). Damit laufen GGUF-Modelle aller Familien: Qwen, Llama, Mistral, Gemma, Phi und viele mehr. */
object LlamaNative {
    interface Sink { fun onBytes(piece: ByteArray) }

    /** null = geladen, sonst der Grund, warum es auf diesem Gerät nicht geht. */
    val loadError: String? by lazy {
        try {
            val own = System.getProperty("pixie.llama.lib")
            if (own != null) System.load(own) else System.loadLibrary(if (fastCpu()) "pixiellama_fast" else "pixiellama")
            null
        } catch (e: Throwable) { e.message ?: "unbekannt" }
    }

    /** Neuere Prozessoren (auch Tensor G5) können Matrizen viel schneller rechnen. Auf älteren würde diese Variante abstürzen. */
    private fun fastCpu(): Boolean = try { supportsFast(File("/proc/cpuinfo").readText()) } catch (_: Exception) { false }

    /** Nur wenn jeder Kern alle drei Fähigkeiten meldet. */
    fun supportsFast(cpuinfo: String): Boolean {
        val f = cpuinfo.lineSequence().filter { it.startsWith("Features") }.map { it.substringAfter(':').trim().split(' ').toSet() }.toList()
        return f.isNotEmpty() && f.all { it.containsAll(listOf("asimddp", "i8mm", "asimdhp")) }
    }

    external fun load(path: ByteArray, contextTokens: Int, threads: Int, embedding: Boolean): Long
    external fun free(handle: Long)
    external fun cancel(handle: Long)
    external fun contextSize(handle: Long): Int
    external fun countTokens(handle: Long, text: ByteArray): Int
    external fun chatTemplate(handle: Long): ByteArray
    external fun format(handle: Long, roles: Array<ByteArray>, texts: Array<ByteArray>): ByteArray
    external fun generate(handle: Long, prompt: ByteArray, maxTokens: Int, temperature: Float, seed: Int, grammar: ByteArray?, trigger: ByteArray?, sink: Sink): Int
    external fun embed(handle: Long, text: ByteArray): FloatArray
}
