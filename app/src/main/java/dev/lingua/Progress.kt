package dev.lingua

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Simple Leitner boxes (0..5) per item, plus XP and a daily streak.
 * Box 0 = new or recently wrong, box 5 = well known.
 */
class Progress(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("progress", Context.MODE_PRIVATE)

    private fun boxes(lang: String): JSONObject =
        runCatching { JSONObject(prefs.getString("b_$lang", "{}")!!) }.getOrDefault(JSONObject())

    fun box(lang: String, key: String): Int = boxes(lang).optInt(key, 0)

    fun record(lang: String, key: String, correct: Boolean) {
        val b = boxes(lang)
        val cur = b.optInt(key, 0)
        b.put(key, if (correct) minOf(5, cur + 1) else maxOf(0, cur - 2))
        prefs.edit().putString("b_$lang", b.toString()).apply()
        val gained = if (correct) 10 else 1
        addXp(gained)
        touchStreak()
        addTodayXp(gained)
    }

    /** Share of items in box >= 3. */
    fun mastery(lang: String, keys: List<String>): Int {
        if (keys.isEmpty()) return 0
        val b = boxes(lang)
        return keys.count { b.optInt(it, 0) >= 3 } * 100 / keys.size
    }

    fun learned(lang: String, keys: List<String>): Int {
        val b = boxes(lang)
        return keys.count { b.optInt(it, 0) >= 3 }
    }

    fun reset(lang: String) = prefs.edit().remove("b_$lang").apply()

    val xp: Int get() = prefs.getInt("xp", 0)
    private fun addXp(n: Int) = prefs.edit().putInt("xp", xp + n).apply()

    val todayXp: Int get() = if (prefs.getString("xpDay", "") == today()) prefs.getInt("xpToday", 0) else 0

    val streak: Int
        get() {
            val last = prefs.getString("lastDay", "") ?: ""
            return if (last == today() || last == yesterday()) prefs.getInt("streak", 0) else 0
        }

    private fun touchStreak() {
        val t = today()
        val e = prefs.edit()
        val last = prefs.getString("lastDay", "")
        if (last != t) {
            e.putInt("streak", if (last == yesterday()) prefs.getInt("streak", 0) + 1 else 1)
            e.putString("lastDay", t)
        }
        if (prefs.getString("xpDay", "") != t) { e.putString("xpDay", t); e.putInt("xpToday", 0) }
        e.apply()
    }

    fun addTodayXp(n: Int) {
        val t = today()
        val cur = if (prefs.getString("xpDay", "") == t) prefs.getInt("xpToday", 0) else 0
        prefs.edit().putString("xpDay", t).putInt("xpToday", cur + n).apply()
    }

    private fun fmt() = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private fun today() = fmt().format(Date())
    private fun yesterday() = fmt().format(Date(System.currentTimeMillis() - 86_400_000L))
}
