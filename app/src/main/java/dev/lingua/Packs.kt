package dev.lingua

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Word(val w: String, val t: String, val cat: String = "", val note: String = "")
data class Sentence(val s: String, val t: String)
data class Test(val q: String, val options: List<String>, val answer: Int)

data class Pack(
    val id: String,
    val name: String,
    val native: String,
    val code: String,
    val tts: String,
    val color: String,
    val about: String,
    val words: List<Word>,
    val sentences: List<Sentence>,
    val tests: List<Test>,
    val builtIn: Boolean,
)

/**
 * Language packs: built-in ones live in assets/packs, imported ones in filesDir/packs.
 * An imported pack with the same id as a built-in one is merged into it (new items are added).
 */
object Packs {

    private fun userDir(ctx: Context) = File(ctx.filesDir, "packs").apply { mkdirs() }

    fun loadAll(ctx: Context): List<Pack> {
        val builtIn = (ctx.assets.list("packs") ?: emptyArray())
            .filter { it.endsWith(".json") }
            .mapNotNull { name ->
                runCatching {
                    parsePack(JSONObject(ctx.assets.open("packs/$name").bufferedReader().readText()), true)
                }.getOrNull()
            }
        val user = (userDir(ctx).listFiles() ?: emptyArray())
            .filter { it.name.endsWith(".json") }
            .mapNotNull { f -> runCatching { parsePack(JSONObject(f.readText()), false) }.getOrNull() }

        val result = LinkedHashMap<String, Pack>()
        builtIn.forEach { result[it.id] = it }
        user.forEach { u ->
            val base = result[u.id]
            result[u.id] = if (base == null) u else merge(base, u)
        }
        return result.values.toList()
    }

    private fun merge(a: Pack, b: Pack): Pack {
        val words = (a.words + b.words).distinctBy { it.w.lowercase() + "|" + it.t.lowercase() }
        val sents = (a.sentences + b.sentences).distinctBy { it.s.lowercase() }
        val tests = (a.tests + b.tests).distinctBy { it.q }
        return a.copy(words = words, sentences = sents, tests = tests,
            about = if (b.about.isNotBlank()) b.about else a.about)
    }

    /** Parse user JSON (a single pack object, or an array of packs) and save it. Returns a summary. */
    fun import(ctx: Context, text: String): String {
        val trimmed = text.trim().removePrefix("﻿")
        val objs = if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            (0 until arr.length()).map { arr.getJSONObject(it) }
        } else listOf(JSONObject(trimmed))
        if (objs.isEmpty()) throw IllegalArgumentException("ფაილი ცარიელია")

        val lines = mutableListOf<String>()
        for (o in objs) {
            val p = parsePack(o, false)
            if (p.words.isEmpty() && p.sentences.isEmpty() && p.tests.isEmpty())
                throw IllegalArgumentException("„${p.name}“: არც words, არც sentences, არც tests არ არის")
            val f = File(userDir(ctx), safe(p.id) + ".json")
            // importing the same id again adds to what was imported before
            val merged = if (f.exists()) {
                runCatching { merge(parsePack(JSONObject(f.readText()), false), p) }.getOrDefault(p)
            } else p
            f.writeText(toJson(merged).toString(1))
            lines += "${merged.name}: ${p.words.size} სიტყვა, ${p.sentences.size} წინადადება, ${p.tests.size} ტესტი"
        }
        return lines.joinToString("\n")
    }

    /** Removes the imported part of a pack (built-in content stays). */
    fun deleteImported(ctx: Context, id: String): Boolean = File(userDir(ctx), safe(id) + ".json").delete()

    fun hasImported(ctx: Context, id: String) = File(userDir(ctx), safe(id) + ".json").exists()

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "pack" }

    private fun parsePack(o: JSONObject, builtIn: Boolean): Pack {
        val name = o.optString("name").ifBlank { o.optString("id", "ენა") }
        val id = o.optString("id").ifBlank { name.lowercase() }
        val words = o.optJSONArray("words")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val x = a.optJSONObject(i) ?: return@mapNotNull null
                val w = x.optString("w").ifBlank { x.optString("word") }.trim()
                val t = x.optString("t").ifBlank { x.optString("translation") }.trim()
                if (w.isEmpty() || t.isEmpty()) null
                else Word(w, t, x.optString("cat").ifBlank { x.optString("category") }, x.optString("note"))
            }
        } ?: emptyList()
        val sentences = o.optJSONArray("sentences")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val x = a.optJSONObject(i) ?: return@mapNotNull null
                val s = x.optString("s").ifBlank { x.optString("sentence") }.trim()
                val t = x.optString("t").ifBlank { x.optString("translation") }.trim()
                if (s.isEmpty() || t.isEmpty()) null else Sentence(s, t)
            }
        } ?: emptyList()
        val tests = o.optJSONArray("tests")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val x = a.optJSONObject(i) ?: return@mapNotNull null
                val opts = x.optJSONArray("options") ?: return@mapNotNull null
                val list = (0 until opts.length()).map { opts.optString(it) }.filter { it.isNotBlank() }
                // "answer" may be an index or the text of the right option
                val ans = when (val raw = x.opt("answer")) {
                    is Number -> raw.toInt()
                    is String -> list.indexOf(raw).takeIf { it >= 0 } ?: raw.toIntOrNull() ?: -1
                    else -> -1
                }
                val q = x.optString("q").ifBlank { x.optString("question") }
                if (q.isBlank() || list.size < 2 || ans !in list.indices) null else Test(q, list, ans)
            }
        } ?: emptyList()
        return Pack(
            id = id,
            name = name,
            native = o.optString("native"),
            code = o.optString("code").ifBlank { id.take(3).uppercase() },
            tts = o.optString("tts"),
            color = o.optString("color").ifBlank { "#7CD4FF" },
            about = o.optString("about"),
            words = words, sentences = sentences, tests = tests, builtIn = builtIn,
        )
    }

    private fun toJson(p: Pack): JSONObject = JSONObject().apply {
        put("id", p.id); put("name", p.name); put("native", p.native); put("code", p.code)
        put("tts", p.tts); put("color", p.color); put("about", p.about)
        put("words", JSONArray().apply {
            p.words.forEach { w -> put(JSONObject().put("w", w.w).put("t", w.t).put("cat", w.cat).put("note", w.note)) }
        })
        put("sentences", JSONArray().apply { p.sentences.forEach { put(JSONObject().put("s", it.s).put("t", it.t)) } })
        put("tests", JSONArray().apply {
            p.tests.forEach { t -> put(JSONObject().put("q", t.q).put("options", JSONArray(t.options)).put("answer", t.answer)) }
        })
    }

    const val TEMPLATE = """{
  "id": "xmf",
  "name": "მეგრული",
  "native": "მარგალური",
  "code": "XMF",
  "tts": "",
  "color": "#FF5A6E",
  "words": [
    { "w": "გომორძგუა", "t": "გამარჯობა", "cat": "მისალმება" },
    { "w": "წყარი", "t": "წყალი", "cat": "საგნები", "note": "შენიშვნა (არასავალდებულო)" }
  ],
  "sentences": [
    { "s": "მუჭო რექ?", "t": "როგორ ხარ?" }
  ],
  "tests": [
    { "q": "რას ნიშნავს „ბჟა“?", "options": ["მზე", "მთვარე", "წყალი", "პური"], "answer": 0 }
  ]
}"""
}
