package dev.lingua

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.roundToInt

object C {
    val BG = Color.parseColor("#07080A")
    val FG = Color.parseColor("#D7DAE0")
    val BRIGHT = Color.parseColor("#F2F3F5")
    val DIM = Color.parseColor("#8B929C")
    val FAINT = Color.parseColor("#5E646D")
    val ACCENT = Color.parseColor("#7CD4FF")
    val SOFT = Color.parseColor("#9CC8FF")
    val RED = Color.parseColor("#FF5A6E")
    val OK = Color.parseColor("#6EE7C8")
    val GLASS = Color.parseColor("#0DFFFFFF")
    val STROKE = Color.parseColor("#1FFFFFFF")
}

class MainActivity : Activity() {

    private lateinit var progress: Progress
    private var packs: List<Pack> = emptyList()

    private lateinit var face: WebView
    private lateinit var bubble: TextView
    private lateinit var statsText: TextView
    private lateinit var content: FrameLayout

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val main = Handler(Looper.getMainLooper())

    /** Redraws the current screen (used after rotation and imports). */
    private var current: () -> Unit = { showHome() }
    private var back: (() -> Unit)? = null

    // session state
    private var session: List<Question> = emptyList()
    private var qIndex = 0
    private var correctCount = 0
    private var gainedXp = 0
    private val mistakes = mutableListOf<Question>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        progress = Progress(this)
        packs = Packs.loadAll(this)
        createFace()
        buildShell()
        showHome()
        tts = TextToSpeech(this) { status -> ttsReady = status == TextToSpeech.SUCCESS }
        handleIncoming(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        buildShell()
        current()
    }

    override fun onDestroy() {
        tts?.shutdown()
        face.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val b = back
        if (b != null) b() else super.onBackPressed()
    }

    // ------------------------------------------------------------------ shell

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun createFace() {
        face = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            isLongClickable = true
            setOnLongClickListener { toggleLow(); true }
            loadUrl("file:///android_asset/face.html")
        }
        if (getPrefs().getBoolean("low", false)) main.postDelayed({ face.evaluateJavascript("setLow(true)", null) }, 800)
    }

    private fun getPrefs() = getSharedPreferences("app", Context.MODE_PRIVATE)

    private fun buildShell() {
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        (face.parent as? ViewGroup)?.removeView(face)

        val root = LinearLayout(this).apply {
            orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setPadding(dp(28), dp(22), dp(28), dp(18))
        }

        // left / top: title, hologram, assistant bubble
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text("Lingua", 34f, C.BRIGHT).apply { typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) },
            LinearLayout.LayoutParams(0, wrap(), 1f))
        statsText = mono("", 12f, C.DIM).apply { gravity = Gravity.END }
        head.addView(statsText)
        left.addView(head)

        val faceBox = FrameLayout(this)
        faceBox.addView(face, FrameLayout.LayoutParams(match(), match()))
        bubble = text("", 15f, C.FG).apply {
            background = glass(16, Color.parseColor("#0F7CD4FF"), Color.parseColor("#337CD4FF"))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setLineSpacing(0f, 1.25f)
        }
        if (land) {
            left.addView(faceBox, LinearLayout.LayoutParams(match(), 0, 1f).apply { topMargin = dp(6); bottomMargin = dp(10) })
            left.addView(bubble, LinearLayout.LayoutParams(match(), wrap()))
            root.addView(left, LinearLayout.LayoutParams(0, match(), 0.36f).apply { marginEnd = dp(26) })
        } else {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row.addView(faceBox, LinearLayout.LayoutParams(dp(190), dp(190)))
            row.addView(bubble, LinearLayout.LayoutParams(0, wrap(), 1f).apply { marginStart = dp(10) })
            left.addView(row)
            root.addView(left, LinearLayout.LayoutParams(match(), wrap()).apply { bottomMargin = dp(12) })
        }

        content = FrameLayout(this)
        root.addView(content, if (land) LinearLayout.LayoutParams(0, match(), 0.64f) else LinearLayout.LayoutParams(match(), 0, 1f))
        setContentView(root)
        updateStats()
        say(lastMsg.ifEmpty { greeting() })
    }

    private fun greeting(): String {
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val g = when (h) { in 5..11 -> "დილა მშვიდობისა!"; in 12..17 -> "გამარჯობა!"; else -> "საღამო მშვიდობისა!" }
        val s = progress.streak
        return if (s > 0) "$g  $s დღე ზედიზედ სწავლობ — გააგრძელე." else "$g  აირჩიე ენა და დავიწყოთ."
    }

    private fun toggleLow() {
        val on = !getPrefs().getBoolean("low", false)
        getPrefs().edit().putBoolean("low", on).apply()
        face.evaluateJavascript("setLow($on)", null)
        toast(if (on) "ანიმაციები გაჩერდა (ენერგიის დაზოგვა)" else "ანიმაციები ჩაირთო")
    }

    private fun updateStats() {
        statsText.text = "🔥 ${progress.streak} დღე   ·   დღეს ${progress.todayXp} XP   ·   სულ ${progress.xp}"
    }

    private var lastMsg = ""
    private fun say(msg: String) { lastMsg = msg; bubble.text = msg }

    private fun faceState(s: String, backAfterMs: Long = 0) {
        face.evaluateJavascript("setState('$s')", null)
        if (backAfterMs > 0) main.postDelayed({ face.evaluateJavascript("setState('idle')", null) }, backAfterMs)
    }

    private fun setScreen(view: View, redraw: () -> Unit, onBack: (() -> Unit)?) {
        content.removeAllViews()
        content.addView(view, FrameLayout.LayoutParams(match(), match()))
        current = redraw
        back = onBack
        updateStats()
    }

    private fun scroll(inner: View) = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        isFillViewport = true
        addView(inner)
    }

    // ------------------------------------------------------------------ home

    private fun showHome() {
        faceState("idle")
        val col = vbox()
        col.addView(sectionHeader("ენები", "${packs.size} ენა"))

        val cards = packs.map { langCard(it) } + importCard()
        val cols = if (isLand()) 2 else 2
        cards.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this)
            chunk.forEachIndexed { i, v ->
                row.addView(v, LinearLayout.LayoutParams(0, match(), 1f).apply { if (i > 0) marginStart = dp(12) })
            }
            repeat(cols - chunk.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(12) }) }
            col.addView(row, LinearLayout.LayoutParams(match(), wrap()).apply { bottomMargin = dp(12) })
        }
        col.addView(mono("დიდხანს დააჭირე ენას → პარამეტრები  ·  დიდხანს დააჭირე სახეს → ანიმაციები on/off", 11f, C.FAINT)
            .apply { setPadding(0, dp(4), 0, dp(8)) })
        setScreen(scroll(col), { showHome() }, null)
    }

    private fun langCard(p: Pack): View {
        val color = parseColor(p.color)
        val keys = p.words.map(Quiz::wordKey) + p.sentences.map(Quiz::sentKey)
        val mastery = progress.mastery(p.id, keys)
        val card = vbox().apply {
            background = glass(18)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            isClickable = true
            foreground = ripple()
            setOnClickListener { showLang(p) }
            setOnLongClickListener { langMenu(p); true }
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(badge(p.code, color))
        top.addView(vbox().apply {
            addView(text(p.name, 19f, C.BRIGHT))
            if (p.native.isNotBlank()) addView(mono(p.native, 12f, C.DIM))
        }, LinearLayout.LayoutParams(0, wrap(), 1f).apply { marginStart = dp(12) })
        top.addView(mono("$mastery%", 14f, color))
        card.addView(top)
        card.addView(bar(mastery, color), LinearLayout.LayoutParams(match(), dp(4)).apply { topMargin = dp(14); bottomMargin = dp(10) })
        card.addView(mono("${p.words.size} სიტყვა · ${p.sentences.size} წინადადება" +
            (if (p.tests.isNotEmpty()) " · ${p.tests.size} ტესტი" else ""), 12f, C.DIM))
        return card
    }

    private fun importCard(): View = vbox().apply {
        background = glass(18, Color.parseColor("#08FF5A6E"), Color.parseColor("#40FF5A6E"))
        setPadding(dp(18), dp(16), dp(18), dp(16))
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        foreground = ripple()
        setOnClickListener { importMenu() }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(icon(R.drawable.ic_upload))
        top.addView(text("ატვირთე JSON", 19f, C.BRIGHT), LinearLayout.LayoutParams(wrap(), wrap()).apply { marginStart = dp(12) })
        addView(top)
        addView(mono("ახალი ენა, სიტყვები, წინადადებები ან ტესტები", 12f, C.DIM).apply { setPadding(0, dp(10), 0, 0) })
    }

    private fun langMenu(p: Pack) {
        val items = mutableListOf("პროგრესის განულება")
        if (Packs.hasImported(this, p.id)) items += "ატვირთული ნაწილის წაშლა"
        AlertDialog.Builder(this, R.style.Theme_Lingua_Dialog)
            .setTitle(p.name)
            .setItems(items.toTypedArray()) { _, which ->
                when (items[which]) {
                    "პროგრესის განულება" -> confirm("${p.name}: პროგრესი განულდეს?") {
                        progress.reset(p.id); current()
                    }
                    else -> confirm("${p.name}: ატვირთული სიტყვები და ტესტები წაიშალოს?") {
                        Packs.deleteImported(this, p.id); reloadPacks(); showHome()
                    }
                }
            }.show()
    }

    private fun confirm(msg: String, yes: () -> Unit) {
        AlertDialog.Builder(this, R.style.Theme_Lingua_Dialog)
            .setMessage(msg)
            .setPositiveButton("კი") { _, _ -> yes() }
            .setNegativeButton("არა", null).show()
    }

    // ------------------------------------------------------------------ import

    private fun importMenu() {
        val items = arrayOf("ფაილის არჩევა (.json)", "ტექსტის ჩასმა", "შაბლონის ნახვა / კოპირება")
        AlertDialog.Builder(this, R.style.Theme_Lingua_Dialog)
            .setTitle("ატვირთვა")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> pickFile()
                    1 -> pasteDialog()
                    else -> templateDialog()
                }
            }.show()
    }

    private fun pickFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_FILE)
        } catch (e: Exception) {
            toast("ფაილების აპი ვერ გაიხსნა")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FILE && resultCode == RESULT_OK) data?.data?.let { importUri(it) }
    }

    private fun handleIncoming(i: Intent?) {
        i ?: return
        val uri: Uri? = when (i.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri != null) importUri(uri)
        else if (i.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT)?.let { importText(it) }
    }

    private fun importUri(uri: Uri) {
        val text = try {
            contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        } catch (e: Exception) { null }
        if (text == null) { toast("ფაილი ვერ წავიკითხე"); return }
        importText(text)
    }

    private fun importText(text: String) {
        try {
            val summary = Packs.import(this, text)
            reloadPacks()
            showHome()
            faceState("talk", 1500)
            say("ატვირთულია ✓\n$summary")
        } catch (e: Exception) {
            AlertDialog.Builder(this, R.style.Theme_Lingua_Dialog)
                .setTitle("JSON-ში შეცდომაა")
                .setMessage((e.message ?: e.toString()) + "\n\nშეამოწმე ბრჭყალები და მძიმეები, ან ნახე შაბლონი.")
                .setPositiveButton("შაბლონი") { _, _ -> templateDialog() }
                .setNegativeButton("დახურვა", null).show()
        }
    }

    private fun pasteDialog() {
        val et = EditText(this).apply {
            hint = "ჩასვი JSON აქ"
            setTextColor(C.FG); setHintTextColor(C.FAINT)
            typeface = Typeface.MONOSPACE; textSize = 13f
            minLines = 8; gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val clip = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
        clip?.getItemAt(0)?.coerceToText(this)?.toString()?.takeIf { it.trim().startsWith("{") || it.trim().startsWith("[") }
            ?.let { et.setText(it) }
        AlertDialog.Builder(this, R.style.Theme_Lingua_Dialog)
            .setTitle("JSON ტექსტი")
            .setView(FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(et) })
            .setPositiveButton("ატვირთვა") { _, _ -> importText(et.text.toString()) }
            .setNegativeButton("გაუქმება", null).show()
    }

    private fun templateDialog() {
        val tv = mono(Packs.TEMPLATE, 12f, C.FG).apply { setTextIsSelectable(true); setPadding(dp(20), dp(8), dp(20), dp(8)) }
        AlertDialog.Builder(this, R.style.Theme_Lingua_Dialog)
            .setTitle("JSON შაბლონი")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("კოპირება") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("lingua", Packs.TEMPLATE))
                toast("დაკოპირდა")
            }
            .setNegativeButton("დახურვა", null).show()
    }

    private fun reloadPacks() { packs = Packs.loadAll(this) }

    // ------------------------------------------------------------------ language screen

    private fun showLang(p0: Pack) {
        val p = packs.firstOrNull { it.id == p0.id } ?: p0
        faceState("idle")
        val color = parseColor(p.color)
        val col = vbox()
        col.addView(backHeader(p.name, p.native) { showHome() })

        val keysW = p.words.map(Quiz::wordKey)
        val keysS = p.sentences.map(Quiz::sentKey)
        val stats = LinearLayout(this)
        stats.addView(statTile("სიტყვები", "${progress.learned(p.id, keysW)}/${p.words.size}", color), LinearLayout.LayoutParams(0, wrap(), 1f))
        stats.addView(statTile("წინადადებები", "${progress.learned(p.id, keysS)}/${p.sentences.size}", color),
            LinearLayout.LayoutParams(0, wrap(), 1f).apply { marginStart = dp(12) })
        stats.addView(statTile("ცოდნა", "${progress.mastery(p.id, keysW + keysS)}%", color),
            LinearLayout.LayoutParams(0, wrap(), 1f).apply { marginStart = dp(12) })
        col.addView(stats, LinearLayout.LayoutParams(match(), wrap()).apply { bottomMargin = dp(14) })

        if (p.about.isNotBlank()) col.addView(text(p.about, 13f, C.DIM).apply {
            background = glass(14); setPadding(dp(14), dp(10), dp(14), dp(10)); setLineSpacing(0f, 1.2f)
        }, LinearLayout.LayoutParams(match(), wrap()).apply { bottomMargin = dp(14) })

        data class Tile(val icon: Int, val title: String, val sub: String, val enabled: Boolean, val go: () -> Unit)
        val tiles = listOf(
            Tile(R.drawable.ic_cards, "ბარათები", "გადააბრუნე და დაიმახსოვრე", p.words.isNotEmpty()) { showCards(p) },
            Tile(R.drawable.ic_quiz, Mode.WORDS.title, Mode.WORDS.sub, p.words.size >= 2) { startSession(p, Mode.WORDS) },
            Tile(R.drawable.ic_type, Mode.TYPE.title, Mode.TYPE.sub, p.words.isNotEmpty()) { startSession(p, Mode.TYPE) },
            Tile(R.drawable.ic_quiz, Mode.SENTENCES.title, Mode.SENTENCES.sub, p.sentences.size >= 2) { startSession(p, Mode.SENTENCES) },
            Tile(R.drawable.ic_build, Mode.BUILD.title, Mode.BUILD.sub, p.sentences.any { Quiz.tokens(it.s).size >= 2 }) { startSession(p, Mode.BUILD) },
            Tile(R.drawable.ic_mix, Mode.MIX.title, Mode.MIX.sub, p.words.size >= 2) { startSession(p, Mode.MIX) },
            Tile(R.drawable.ic_repeat, Mode.REVIEW.title, Mode.REVIEW.sub, p.words.size >= 2) { startSession(p, Mode.REVIEW) },
            Tile(R.drawable.ic_test, Mode.TESTS.title, if (p.tests.isEmpty()) "ჯერ არ არის — ატვირთე JSON" else "${p.tests.size} კითხვა",
                p.tests.isNotEmpty()) { startSession(p, Mode.TESTS) },
        )
        val cols = if (isLand()) 2 else 2
        tiles.chunked(cols).forEach { chunk ->
            val row = LinearLayout(this)
            chunk.forEachIndexed { i, t ->
                val v = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = glass(16)
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                    alpha = if (t.enabled) 1f else 0.4f
                    if (t.enabled) { isClickable = true; foreground = ripple(); setOnClickListener { t.go() } }
                    addView(icon(t.icon))
                    addView(vbox().apply {
                        addView(text(t.title, 16f, C.BRIGHT))
                        addView(mono(t.sub, 11f, C.DIM))
                    }, LinearLayout.LayoutParams(0, wrap(), 1f).apply { marginStart = dp(14) })
                }
                row.addView(v, LinearLayout.LayoutParams(0, match(), 1f).apply { if (i > 0) marginStart = dp(12) })
            }
            col.addView(row, LinearLayout.LayoutParams(match(), wrap()).apply { bottomMargin = dp(12) })
        }
        say("${p.name}: რით დავიწყოთ? თუ ახალი ხარ, სცადე ბარათები, მერე სიტყვების ტესტი.")
        setScreen(scroll(col), { showLang(p) }, { showHome() })
    }

    // ------------------------------------------------------------------ flashcards

    private fun showCards(p: Pack) {
        val deck = p.words.shuffled().sortedBy { progress.box(p.id, Quiz.wordKey(it)) }.take(20).shuffled()
        if (deck.isEmpty()) return
        var i = 0
        var flipped = false
        var known = 0

        val col = vbox()
        col.addView(backHeader("ბარათები", p.name) { showLang(p) })
        val counter = mono("", 12f, C.DIM)
        col.addView(counter)
        val card = vbox().apply {
            gravity = Gravity.CENTER
            background = glass(22, Color.parseColor("#0C7CD4FF"), Color.parseColor("#337CD4FF"))
            setPadding(dp(24), dp(24), dp(24), dp(24))
            isClickable = true
            foreground = ripple()
        }
        val front = text("", 34f, C.BRIGHT).apply { gravity = Gravity.CENTER }
        val backT = text("", 22f, C.ACCENT).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0) }
        val hint = mono("შეეხე, რომ ნახო თარგმანი", 11f, C.FAINT).apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0) }
        card.addView(front); card.addView(backT); card.addView(hint)
        col.addView(card, LinearLayout.LayoutParams(match(), dp(260)).apply { topMargin = dp(10); bottomMargin = dp(14) })

        val btnRow = LinearLayout(this)
        val no = button("არ ვიცი", C.RED)
        val yes = button("ვიცი", C.OK)
        btnRow.addView(no, LinearLayout.LayoutParams(0, dp(52), 1f))
        btnRow.addView(yes, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginStart = dp(12) })
        col.addView(btnRow)

        lateinit var render: () -> Unit
        render = {
            val w = deck[i]
            counter.text = "${i + 1} / ${deck.size}" + (if (w.cat.isNotBlank()) "  ·  ${w.cat}" else "")
            front.text = w.w
            backT.text = if (flipped) (w.t + (if (w.note.isNotBlank()) "\n" + w.note else "")) else ""
            hint.visibility = if (flipped) View.GONE else View.VISIBLE
            btnRow.alpha = if (flipped) 1f else 0.5f
        }
        card.setOnClickListener {
            flipped = !flipped
            if (flipped) speakIn(p, deck[i].w)
            render()
        }
        fun answer(k: Boolean) {
            if (!flipped) { flipped = true; render(); return }
            progress.record(p.id, Quiz.wordKey(deck[i]), k)
            if (k) known++
            updateStats()
            if (i + 1 >= deck.size) {
                faceState("talk", 1800)
                say("ბარათები დასრულდა: $known / ${deck.size} იცოდი.")
                showLang(p)
                return
            }
            i++; flipped = false; render()
        }
        no.setOnClickListener { answer(false) }
        yes.setOnClickListener { answer(true) }
        render()
        say("შეეხე ბარათს, ნახე თარგმანი და მონიშნე — იცოდი თუ არა.")
        setScreen(scroll(col), { showCards(p) }, { showLang(p) })
    }

    // ------------------------------------------------------------------ test session

    private fun startSession(p: Pack, mode: Mode) {
        session = Quiz.build(p, mode, progress)
        if (session.isEmpty()) {
            toast(if (mode == Mode.REVIEW) "გასამეორებელი არაფერია — ყველაფერი კარგად იცი!" else "ამ რეჟიმისთვის მასალა არ არის")
            return
        }
        qIndex = 0; correctCount = 0; gainedXp = 0; mistakes.clear()
        say("${mode.title}: ${session.size} კითხვა. წარმატებები!")
        showQuestion(p, mode)
    }

    private fun showQuestion(p: Pack, mode: Mode) {
        val q = session[qIndex]
        val color = parseColor(p.color)
        faceState("idle")
        val col = vbox()
        col.addView(backHeader(mode.title, p.name) {
            confirm("ტესტი შეწყდეს?") { showLang(p) }
        })

        // progress bar
        col.addView(bar(qIndex * 100 / session.size, color), LinearLayout.LayoutParams(match(), dp(4)).apply { bottomMargin = dp(6) })
        col.addView(mono("${qIndex + 1} / ${session.size}   ·   ${q.label}", 12f, C.DIM))

        val promptRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        promptRow.addView(text(q.prompt, if (q.prompt.length > 40) 22f else 30f, C.BRIGHT),
            LinearLayout.LayoutParams(0, wrap(), 1f))
        if (q.speak != null && !q.speakAnswer && canSpeak(p)) {
            promptRow.addView(icon(R.drawable.ic_speak).apply {
                setPadding(dp(10), dp(10), dp(10), dp(10))
                foreground = ripple()
                setOnClickListener { speakIn(p, q.speak) }
            })
        }
        col.addView(promptRow, LinearLayout.LayoutParams(match(), wrap()).apply { topMargin = dp(14); bottomMargin = dp(18) })
        if (q.speak != null && !q.speakAnswer) speakIn(p, q.speak)

        val feedback = text("", 15f, C.FG).apply { setPadding(0, dp(12), 0, dp(4)) }
        val next = button(if (qIndex + 1 < session.size) "შემდეგი  →" else "შედეგები  →", C.ACCENT).apply { visibility = View.GONE }
        next.setOnClickListener {
            if (qIndex + 1 < session.size) { qIndex++; showQuestion(p, mode) } else showResults(p, mode)
        }

        fun done(ok: Boolean, given: String) {
            progress.record(p.id, q.key, ok)
            if (ok) { correctCount++; gainedXp += 10 } else { gainedXp += 1; mistakes += q }
            updateStats()
            if (ok) {
                feedback.setTextColor(C.OK)
                feedback.text = "სწორია!  +10 XP"
                faceState("talk", 1300)
                say(listOf("ყოჩაღ!", "ზუსტად!", "კარგია, გააგრძელე!", "შესანიშნავია!").random())
            } else {
                feedback.setTextColor(C.RED)
                feedback.text = "სწორი პასუხი: ${q.answer}"
                faceState("think", 1300)
                say(if (given.isNotBlank()) "„$given“ არ არის სწორი. სწორია: ${q.answer}" else "სწორია: ${q.answer}")
            }
            if (q.speakAnswer) speakIn(p, q.speak ?: q.answer)
            next.visibility = View.VISIBLE
        }

        when (q.kind) {
            Kind.CHOICE -> {
                val buttons = mutableListOf<TextView>()
                q.options.chunked(2).forEach { pair ->
                    val row = LinearLayout(this)
                    pair.forEachIndexed { i, opt ->
                        val b = button(opt, C.FG).apply { textSize = if (opt.length > 30) 14f else 17f; setPadding(dp(14), dp(14), dp(14), dp(14)) }
                        buttons += b
                        row.addView(b, LinearLayout.LayoutParams(0, match(), 1f).apply { if (i > 0) marginStart = dp(12) })
                    }
                    if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(12) })
                    col.addView(row, LinearLayout.LayoutParams(match(), wrap()).apply { bottomMargin = dp(12) })
                }
                buttons.forEach { b ->
                    b.setOnClickListener {
                        val chosen = b.text.toString()
                        val ok = Quiz.same(chosen, q.answer)
                        buttons.forEach { x ->
                            x.isClickable = false
                            when {
                                Quiz.same(x.text.toString(), q.answer) -> tint(x, C.OK)
                                x === b -> tint(x, C.RED)
                                else -> { x.alpha = 0.45f }
                            }
                        }
                        done(ok, chosen)
                    }
                }
            }
            Kind.TYPE -> {
                val et = EditText(this).apply {
                    hint = "ჩაწერე აქ…"
                    setTextColor(C.BRIGHT); setHintTextColor(C.FAINT); textSize = 22f
                    background = glass(14)
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                    isSingleLine = true
                    imeOptions = EditorInfo.IME_ACTION_DONE
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                }
                col.addView(et, LinearLayout.LayoutParams(match(), wrap()).apply { bottomMargin = dp(12) })
                val row = LinearLayout(this)
                val skip = button("არ ვიცი", C.DIM)
                val check = button("შემოწმება", C.ACCENT)
                row.addView(skip, LinearLayout.LayoutParams(0, dp(52), 1f))
                row.addView(check, LinearLayout.LayoutParams(0, dp(52), 2f).apply { marginStart = dp(12) })
                col.addView(row)
                fun submit(give: Boolean) {
                    if (!et.isEnabled) return
                    val typed = et.text.toString()
                    if (!give && typed.isBlank()) return
                    et.isEnabled = false; row.visibility = View.GONE
                    hideKeyboard(et)
                    val ok = !give && Quiz.accepts(q.answer, typed)
                    tint(et, if (ok) C.OK else C.RED)
                    done(ok, typed)
                }
                check.setOnClickListener { submit(false) }
                skip.setOnClickListener { submit(true) }
                et.setOnEditorActionListener { _, _, _ -> submit(false); true }
                et.requestFocus()
            }
            Kind.BUILD -> {
                val picked = mutableListOf<TextView>()
                val answerArea = FlowLayout(this, dp(8), dp(8)).apply {
                    minimumHeight = dp(64)
                    background = glass(14, Color.parseColor("#08FFFFFF"), Color.parseColor("#2E7CD4FF"))
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                }
                val pool = FlowLayout(this, dp(8), dp(8)).apply { setPadding(0, dp(14), 0, dp(14)) }
                col.addView(answerArea, LinearLayout.LayoutParams(match(), wrap()))
                col.addView(pool, LinearLayout.LayoutParams(match(), wrap()))
                var locked = false
                q.tokens.forEach { tok ->
                    val chip = chip(tok)
                    chip.setOnClickListener {
                        if (locked) return@setOnClickListener
                        if (chip.parent === pool) {
                            pool.removeView(chip); answerArea.addView(chip); picked += chip
                        } else {
                            answerArea.removeView(chip); pool.addView(chip); picked -= chip
                        }
                    }
                    pool.addView(chip)
                }
                val check = button("შემოწმება", C.ACCENT)
                col.addView(check, LinearLayout.LayoutParams(match(), dp(52)))
                check.setOnClickListener {
                    if (picked.isEmpty()) return@setOnClickListener
                    locked = true
                    check.visibility = View.GONE
                    val built = picked.joinToString(" ") { it.text }
                    val ok = Quiz.same(built, q.answer)
                    picked.forEach { tint(it, if (ok) C.OK else C.RED) }
                    done(ok, built)
                }
            }
        }

        col.addView(feedback)
        col.addView(next, LinearLayout.LayoutParams(match(), dp(52)).apply { topMargin = dp(6) })
        setScreen(scroll(col), { showQuestion(p, mode) }, { confirm("ტესტი შეწყდეს?") { showLang(p) } })
    }

    private fun showResults(p: Pack, mode: Mode) {
        val pct = correctCount * 100 / session.size.coerceAtLeast(1)
        val color = parseColor(p.color)
        val col = vbox()
        col.addView(backHeader("შედეგი", "${p.name} · ${mode.title}") { showLang(p) })
        val big = vbox().apply {
            gravity = Gravity.CENTER
            background = glass(22, Color.parseColor("#0C7CD4FF"), Color.parseColor("#337CD4FF"))
            setPadding(dp(20), dp(22), dp(20), dp(22))
            addView(text("$correctCount / ${session.size}", 48f, C.BRIGHT).apply { gravity = Gravity.CENTER })
            addView(mono("$pct%   ·   +$gainedXp XP", 14f, color).apply { gravity = Gravity.CENTER })
        }
        col.addView(big, LinearLayout.LayoutParams(match(), wrap()).apply { bottomMargin = dp(16) })
        if (mistakes.isNotEmpty()) {
            col.addView(mono("გასამეორებელი", 12f, C.DIM).apply { setPadding(0, 0, 0, dp(8)) })
            mistakes.distinctBy { it.key }.forEach { m ->
                col.addView(LinearLayout(this).apply {
                    background = glass(12)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    addView(text(m.prompt, 15f, C.FG), LinearLayout.LayoutParams(0, wrap(), 1f))
                    addView(text(m.answer, 15f, C.RED).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, wrap(), 1f))
                }, LinearLayout.LayoutParams(match(), wrap()).apply { bottomMargin = dp(8) })
            }
        }
        val row = LinearLayout(this)
        val again = button("თავიდან", C.ACCENT).apply { setOnClickListener { startSession(p, mode) } }
        val backB = button("ენაზე დაბრუნება", C.FG).apply { setOnClickListener { showLang(p) } }
        row.addView(backB, LinearLayout.LayoutParams(0, dp(52), 1f))
        row.addView(again, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginStart = dp(12) })
        col.addView(row, LinearLayout.LayoutParams(match(), wrap()).apply { topMargin = dp(8) })

        faceState("talk", 2000)
        say(when {
            pct == 100 -> "იდეალურია! ყველა სწორია. 🎉"
            pct >= 70 -> "ძალიან კარგი შედეგია — $pct%."
            pct >= 40 -> "ცუდი არაა. შეცდომები გაიმეორე და ისევ სცადე."
            else -> "არა უშავს — ჯერ ბარათებით გაიმეორე, მერე ისევ ტესტი."
        })
        setScreen(scroll(col), { showResults(p, mode) }, { showLang(p) })
    }

    // ------------------------------------------------------------------ speech

    private fun canSpeak(p: Pack) = ttsReady && p.tts.isNotBlank()

    private fun speakIn(p: Pack, text: String) {
        if (!canSpeak(p)) return
        val t = tts ?: return
        val loc = Locale.forLanguageTag(p.tts)
        if (t.isLanguageAvailable(loc) < TextToSpeech.LANG_AVAILABLE) return
        t.setLanguage(loc)
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "lingua")
    }

    // ------------------------------------------------------------------ view helpers

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun match() = ViewGroup.LayoutParams.MATCH_PARENT
    private fun wrap() = ViewGroup.LayoutParams.WRAP_CONTENT
    private fun isLand() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun vbox() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun text(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
    }

    private fun mono(s: String, size: Float, color: Int) = text(s, size, color).apply { typeface = Typeface.MONOSPACE }

    private fun glass(radius: Int, fill: Int = C.GLASS, stroke: Int = C.STROKE) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(fill)
        setStroke(dp(1), stroke)
    }

    private fun ripple() = android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(Color.parseColor("#22FFFFFF")), null,
        GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(Color.WHITE) })

    private fun button(label: String, color: Int) = text(label, 16f, color).apply {
        gravity = Gravity.CENTER
        background = glass(16)
        foreground = ripple()
        isClickable = true
    }

    private fun chip(label: String) = text(label, 18f, C.BRIGHT).apply {
        background = glass(12, Color.parseColor("#14FFFFFF"), Color.parseColor("#33FFFFFF"))
        setPadding(dp(14), dp(9), dp(14), dp(9))
        foreground = ripple()
        isClickable = true
    }

    private fun tint(v: View, color: Int) {
        v.background = glass(16, Color.argb(30, Color.red(color), Color.green(color), Color.blue(color)), color)
        if (v is TextView && v !is EditText) v.setTextColor(color)
    }

    private fun icon(res: Int) = ImageView(this).apply {
        setImageResource(res)
        layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
        setPadding(dp(9), dp(9), dp(9), dp(9))
        background = glass(12, Color.parseColor("#0F7CD4FF"), Color.parseColor("#2E7CD4FF"))
    }

    private fun badge(code: String, color: Int) = text(code, 13f, color).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        gravity = Gravity.CENTER
        background = glass(12, Color.argb(26, Color.red(color), Color.green(color), Color.blue(color)),
            Color.argb(110, Color.red(color), Color.green(color), Color.blue(color)))
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
    }

    private fun bar(pct: Int, color: Int): View = LinearLayout(this).apply {
        background = GradientDrawable().apply { cornerRadius = dp(2).toFloat(); setColor(Color.parseColor("#14FFFFFF")) }
        val p = pct.coerceIn(0, 100)
        addView(View(context).apply {
            background = GradientDrawable().apply { cornerRadius = dp(2).toFloat(); setColor(color) }
        }, LinearLayout.LayoutParams(0, match(), p.toFloat()))
        addView(View(context), LinearLayout.LayoutParams(0, match(), (100 - p).toFloat()))
    }

    private fun sectionHeader(title: String, right: String) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dp(14))
        addView(text(title, 22f, C.BRIGHT), LinearLayout.LayoutParams(0, wrap(), 1f))
        addView(mono(right, 12f, C.DIM))
    }

    private fun backHeader(title: String, sub: String, onBack: () -> Unit) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dp(14))
        addView(icon(R.drawable.ic_back).apply { foreground = ripple(); setOnClickListener { onBack() } })
        addView(vbox().apply {
            addView(text(title, 22f, C.BRIGHT))
            if (sub.isNotBlank()) addView(mono(sub, 12f, C.DIM))
        }, LinearLayout.LayoutParams(0, wrap(), 1f).apply { marginStart = dp(14) })
    }

    private fun statTile(label: String, value: String, color: Int) = vbox().apply {
        background = glass(14)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        addView(mono(label, 11f, C.DIM))
        addView(text(value, 22f, color))
    }

    private fun parseColor(s: String) = runCatching { Color.parseColor(s) }.getOrDefault(C.ACCENT)

    private fun hideKeyboard(v: View) {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQ_FILE = 41
    }
}
