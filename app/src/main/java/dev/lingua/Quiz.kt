package dev.lingua

import java.text.Normalizer
import java.util.Locale

enum class Kind { CHOICE, TYPE, BUILD }

enum class Mode(val title: String, val sub: String) {
    WORDS("სიტყვები", "აირჩიე სწორი თარგმანი"),
    TYPE("ჩაწერა", "თარგმანი → ჩაწერე სიტყვა"),
    SENTENCES("წინადადებები", "აირჩიე სწორი თარგმანი"),
    BUILD("ააწყვე", "დაალაგე სიტყვები სწორად"),
    MIX("შერეული", "ყველა ტიპის კითხვა"),
    REVIEW("გამეორება", "რაც ჯერ კარგად არ იცი"),
    TESTS("ჩემი ტესტები", "JSON-იდან ატვირთული"),
}

data class Question(
    val kind: Kind,
    val label: String,          // small header, e.g. "თარგმნე"
    val prompt: String,         // big text
    val answer: String,
    val options: List<String> = emptyList(),
    val tokens: List<String> = emptyList(),
    val key: String,            // progress key
    val speak: String? = null,  // text to read aloud (in the learned language)
    val speakAnswer: Boolean = false,
)

object Quiz {

    fun wordKey(w: Word) = "w:" + w.w
    fun sentKey(s: Sentence) = "s:" + s.s
    fun testKey(t: Test) = "t:" + t.q

    fun build(pack: Pack, mode: Mode, progress: Progress, count: Int = 10): List<Question> {
        val box = { key: String -> progress.box(pack.id, key) }
        // weakest items first, random inside the same box
        fun <T> pick(items: List<T>, key: (T) -> String, n: Int): List<T> =
            items.shuffled().sortedBy { box(key(it)) }.take(n).shuffled()

        val qs = mutableListOf<Question>()
        when (mode) {
            Mode.WORDS -> pick(pack.words, ::wordKey, count).forEach { qs += wordChoice(pack, it) }
            Mode.TYPE -> pick(pack.words, ::wordKey, count).forEach { qs += wordType(it) }
            Mode.SENTENCES -> pick(pack.sentences, ::sentKey, count).forEach { qs += sentChoice(pack, it) }
            Mode.BUILD -> pick(pack.sentences.filter { tokens(it.s).size >= 2 }, ::sentKey, count)
                .forEach { qs += sentBuild(pack, it) }
            Mode.TESTS -> pick(pack.tests, ::testKey, count).forEach { qs += custom(it) }
            Mode.MIX -> {
                val w = pick(pack.words, ::wordKey, 6)
                val s = pick(pack.sentences, ::sentKey, 3)
                w.forEachIndexed { i, x -> qs += if (i % 3 == 2) wordType(x) else wordChoice(pack, x) }
                s.forEachIndexed { i, x ->
                    qs += if (i % 2 == 0 && tokens(x.s).size >= 2) sentBuild(pack, x) else sentChoice(pack, x)
                }
                pick(pack.tests, ::testKey, 1).forEach { qs += custom(it) }
                qs.shuffle()
            }
            Mode.REVIEW -> {
                val w = pack.words.filter { box(wordKey(it)) < 3 }
                val s = pack.sentences.filter { box(sentKey(it)) < 3 }
                pick(w, ::wordKey, 7).forEach { qs += wordChoice(pack, it) }
                pick(s, ::sentKey, 3).forEach { qs += sentChoice(pack, it) }
                qs.shuffle()
            }
        }
        return qs
    }

    private fun options(answer: String, pool: List<String>): List<String> {
        val others = pool.map { it.trim() }.filter { !same(it, answer) }.distinctBy { norm(it) }.shuffled().take(3)
        return (others + answer).shuffled()
    }

    private fun wordChoice(pack: Pack, w: Word): Question {
        val reverse = Math.random() < 0.35 && pack.words.size >= 4
        return if (!reverse) Question(
            Kind.CHOICE, "რას ნიშნავს?" + catSuffix(w), w.w, w.t,
            options(w.t, pack.words.map { it.t }), key = wordKey(w), speak = w.w,
        ) else Question(
            Kind.CHOICE, "როგორ იქნება ${adverb(pack.name)}?" + catSuffix(w), w.t, w.w,
            options(w.w, pack.words.map { it.w }), key = wordKey(w), speak = w.w, speakAnswer = true,
        )
    }

    /** "მეგრული" -> "მეგრულად"; other names are left as they are. */
    private fun adverb(name: String) = if (name.endsWith("ი")) name.dropLast(1) + "ად" else name

    private fun catSuffix(w: Word) = if (w.cat.isNotBlank()) "  ·  ${w.cat}" else ""

    private fun wordType(w: Word) =
        Question(Kind.TYPE, "ჩაწერე სიტყვა" + catSuffix(w), w.t, w.w, key = wordKey(w), speak = w.w, speakAnswer = true)

    private fun sentChoice(pack: Pack, s: Sentence) =
        Question(Kind.CHOICE, "თარგმნე წინადადება", s.s, s.t,
            options(s.t, pack.sentences.map { it.t }), key = sentKey(s), speak = s.s)

    private fun sentBuild(pack: Pack, s: Sentence): Question {
        val own = tokens(s.s)
        // a couple of distractor words from other sentences
        val extra = pack.sentences.filter { it != s }.flatMap { tokens(it.s) }
            .filter { t -> own.none { same(it, t) } }.distinctBy { norm(it) }.shuffled().take(2)
        return Question(Kind.BUILD, "ააწყვე წინადადება", s.t, s.s,
            tokens = (own + extra).shuffled(), key = sentKey(s), speak = s.s, speakAnswer = true)
    }

    private fun custom(t: Test) =
        Question(Kind.CHOICE, "ტესტი", t.q, t.options[t.answer], t.options.shuffled(), key = testKey(t))

    /** Words of a sentence with trailing punctuation stripped (¿¡ too). */
    fun tokens(s: String): List<String> =
        s.split(Regex("\\s+")).map { it.trim('.', ',', '!', '?', '¿', '¡', '…', ';', ':', '"', '„', '“') }
            .filter { it.isNotEmpty() }

    fun norm(s: String): String {
        val n = Normalizer.normalize(s.lowercase(Locale.ROOT).replace('ё', 'е'), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        return n.replace(Regex("[\\p{Punct}¿¡…„“”«»]"), " ").replace(Regex("\\s+"), " ").trim()
    }

    fun same(a: String, b: String) = norm(a) == norm(b)

    /** For typed answers: exact after normalising; also accept "to go" for "go". */
    fun accepts(answer: String, typed: String): Boolean {
        if (same(answer, typed)) return true
        val a = norm(answer)
        return a.startsWith("to ") && a.removePrefix("to ") == norm(typed)
    }
}
