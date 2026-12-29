@file:Suppress("PackageDirectoryMismatch")

package android.content

import app.pixie.pc.writeAtomic
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File

/** Kleine Einstellungen als JSON-Datei. Jede Änderung wird sofort und vollständig geschrieben (erst neu, dann austauschen). */
class SharedPreferences(private val file: File) {
    private val map: MutableMap<String, JsonElement> = LinkedHashMap<String, JsonElement>().also { m ->
        if (file.exists()) {
            try { m.putAll(Json.parseToJsonElement(file.readText()) as JsonObject) }
            // Eine beschädigte Datei nie stillschweigend überschreiben, sondern beiseitelegen.
            catch (_: Exception) { file.copyTo(File(file.path + ".defekt-" + System.currentTimeMillis()), overwrite = true) }
        }
    }

    val all: Map<String, Any?> @Synchronized get() = map.toMap()
    private fun prim(k: String) = synchronized(this) { map[k] as? JsonPrimitive }

    fun getString(k: String, d: String?): String? = prim(k)?.takeIf { it.isString }?.content ?: d
    fun getBoolean(k: String, d: Boolean): Boolean = prim(k)?.booleanOrNull ?: d
    fun getInt(k: String, d: Int): Int = prim(k)?.intOrNull ?: d
    fun getLong(k: String, d: Long): Long = prim(k)?.longOrNull ?: d
    fun getStringSet(k: String, d: Set<String>?): Set<String>? = synchronized(this) { (map[k] as? JsonArray)?.map { (it as JsonPrimitive).content }?.toSet() } ?: d

    fun edit() = Editor()

    inner class Editor {
        private val put = LinkedHashMap<String, JsonElement?>()
        fun putString(k: String, v: String?) = apply { put[k] = v?.let { JsonPrimitive(it) } }
        fun putBoolean(k: String, v: Boolean) = apply { put[k] = JsonPrimitive(v) }
        fun putInt(k: String, v: Int) = apply { put[k] = JsonPrimitive(v) }
        fun putLong(k: String, v: Long) = apply { put[k] = JsonPrimitive(v) }
        fun putStringSet(k: String, v: Set<String>) = apply { put[k] = JsonArray(v.map { JsonPrimitive(it) }) }
        fun remove(k: String) = apply { put[k] = null }
        fun apply() = synchronized(this@SharedPreferences) {
            put.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            file.writeAtomic(JsonObject(map).toString())
        }
    }
}
