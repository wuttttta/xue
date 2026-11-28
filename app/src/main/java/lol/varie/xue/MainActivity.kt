package lol.varie.xue

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Settings: turn the service on, marks on/off, the ƒ legend, data refresh, and which apps give boxes. */
class MainActivity : Activity() {
    companion object {
        private const val EXPORT = 2
        /** Groups shown per app in settings (the export has all). */
        private const val SHOWN_GROUPS = 60
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var enable: Button
    private lateinit var data: TextView
    private lateinit var apps: LinearLayout
    /** Apps opened in the list (showing their characters). */
    private val expanded = HashSet<String>()
    private var appsVersion = -1
    private var appsAt = 0L
    private lateinit var mine: TextView
    private lateinit var codeIn: EditText
    private var tapStatus: TextView? = null
    private lateinit var problems: LinearLayout
    private lateinit var problemText: TextView
    private var ocrStatus: TextView? = null
    private lateinit var panelLine: TextView
    /** Sign-in in progress or its error; null shows the saved state. */
    private var panelNote: String? = null
    private var dp = 1f
    private var dark = false
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 1000)
        }
    }

    private fun fg() = if (dark) Color.rgb(0xe6, 0xe8, 0xeb) else Color.rgb(0x1d, 0x21, 0x26)
    private fun muted() = if (dark) Color.rgb(0x9a, 0xa3, 0xad) else Color.rgb(0x5f, 0x68, 0x72)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dp = resources.displayMetrics.density
        dark = Palette.isDark(this)
        val prefs = Prefs.get(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (28 * dp).toInt(), (20 * dp).toInt(), (28 * dp).toInt())
        }
        // The title, with the installed version to its right.
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.BOTTOM
            addView(text("学", 34f, bold = true))
            addView(text("v$version", 14f, muted()).apply {
                setPadding((10 * dp).toInt(), 0, 0, (10 * dp).toInt())
            })
        })
        col.addView(text("Marks the Chinese characters on screen, in any app: yours by your level, the rest by how common they are (ƒ).", 15f, muted()))

        col.addView(heading("Service"))
        status = text("", 15f)
        col.addView(status)
        enable = button("Open accessibility settings") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        col.addView(enable)
        if (Build.VERSION.SDK_INT >= 33) {
            col.addView(text(
                "Installed from a file, Android may grey out \"学 marks\" (restricted setting). Then: App info → ⋮ → " +
                    "Allow restricted settings, and try again.", 13f, muted()))
            col.addView(button("Open app info") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            })
        }

        col.addView(heading("Look up"))
        if (Build.VERSION.SDK_INT >= 33) {
            col.addView(Switch(this).apply {
                text = "Tap mode: tap or drag on characters"
                textSize = 16f
                setTextColor(fg())
                isChecked = prefs.getBoolean(Prefs.TAP, false)
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(Prefs.TAP, on).apply() }
            })
            col.addView(text(
                "Tap a character: its card. Drag from a character over a sentence: the quiz opens it, split into words. " +
                    "Every character is 学's, also in links and buttons; touches that don't start on one (scrolling from " +
                    "a blank part, typing) go to the app as usual, and a drag on text selects instead of scrolling. It uses Android's touch exploration, " +
                    "like TalkBack, so some apps may act as if a screen reader were on. The \"学 tap\" Quick Settings " +
                    "tile, or the button in 学's notification, turns it on and off.", 13f, muted()
            ))
            tapStatus = text("", 13f).also { col.addView(it) }
            col.addView(button("Add the ${LookTile.label} tile") {
                val sbm = getSystemService(android.app.StatusBarManager::class.java)
                sbm.requestAddTileService(
                    android.content.ComponentName(this, LookTile::class.java), LookTile.label,
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_tile), mainExecutor,
                ) { }
            })
            col.addView(text(
                "Without tap mode: turn on the floating 学 button below, tap it, then tap a character.", 13f, muted()
            ).apply { setPadding(0, (10 * dp).toInt(), 0, 0) })
        } else {
            col.addView(text(
                "Pull down Quick Settings and tap \"学 look\", then tap a character: its card from the quiz opens over " +
                    "the app. A tap anywhere else goes back to normal.", 14f
            ))
            col.addView(text("To add it: open Quick Settings, edit the tiles and drag \"学 look\" in.", 13f, muted()))
        }
        col.addView(Switch(this).apply {
            text = "Quiz me instead of showing the card"
            textSize = 16f
            setTextColor(fg())
            isChecked = prefs.getBoolean(Prefs.QUIZ, false)
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(Prefs.QUIZ, on).apply() }
        })
        col.addView(text(
            "Off: a tapped character opens its card (meaning, your date and error rate, frequency). " +
                "On: the quiz asks it as a question.", 13f, muted()
        ))

        col.addView(heading("Selections"))
        col.addView(Switch(this).apply {
            text = "Copy what I select to the clipboard"
            textSize = 16f
            setTextColor(fg())
            isChecked = prefs.getBoolean(Prefs.COPY, true)
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(Prefs.COPY, on).apply() }
        })
        col.addView(text(
            "A sentence dragged over in tap mode or Lens is copied as well as opened in the quiz.", 13f, muted()
        ))

        col.addView(heading("Lens"))
        col.addView(text(
            "Like Google Lens on the screen: \"Lens\" in 学's notification, or the \"学 lens\" Quick Settings tile, " +
                "freezes the screen with every character on it marked, the app's text and the Chinese in pictures. " +
                "Tap a character for its card, drag over a sentence to open it in the quiz, × or Back to close. " +
                "The app underneath gets nothing while it's open. (In tap mode, a drag from a character also opens " +
                "the sentence.)", 14f
        ))
        if (Build.VERSION.SDK_INT >= 33) {
            col.addView(button("Add the 学 lens tile") {
                getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
                    android.content.ComponentName(this, LensTile::class.java), "学 lens",
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_select), mainExecutor,
                ) { }
            })
        }

        if (Build.VERSION.SDK_INT >= 30) {
            col.addView(heading("Images and video (OCR)"))
            col.addView(Switch(this).apply {
                text = "Read characters in images"
                textSize = 16f
                setTextColor(fg())
                isChecked = prefs.getBoolean(Prefs.OCR, false)
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
                setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(Prefs.OCR, on).apply() }
            })
            col.addView(text(
                "An extra mode: 学 takes a screenshot every ${OcrMode.EVERY_MS / 1000.0} s and after each scroll, and reads " +
                    "the Chinese in pictures, video and games on the phone. The first time, Google Play services " +
                    "downloads the recognition model (once; offline after that). Their characters get the same " +
                    "marks and open the same card. Uses more battery: turn it on when you need it, with the " +
                    "\"学 OCR\" Quick Settings tile.", 13f, muted()
            ))
            ocrStatus = text("", 13f).also { col.addView(it) }
            if (Build.VERSION.SDK_INT >= 33) {
                col.addView(button("Add the 学 OCR tile") {
                    getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
                        android.content.ComponentName(this, OcrTile::class.java), "学 OCR",
                        android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_ocr), mainExecutor,
                    ) { }
                })
            }
        }

        col.addView(heading("Display"))
        col.addView(Switch(this).apply {
            text = "Show marks"
            textSize = 16f
            setTextColor(fg())
            isChecked = prefs.getBoolean(Prefs.SHOW, true)
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(Prefs.SHOW, on).apply() }
        })
        col.addView(Switch(this).apply {
            text = "Floating 学 button for look up"
            textSize = 16f
            setTextColor(fg())
            isChecked = prefs.getBoolean(Prefs.BUTTON, false)
            setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(Prefs.BUTTON, on).apply() }
        })

        // Problems: shown only when something went wrong (a crash, or a part switched off).
        problems = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        problems.addView(heading("Problems"))
        problemText = text("", 13f).apply { setTextIsSelectable(true) }
        problems.addView(problemText)
        problems.addView(LinearLayout(this).apply {
            addView(button("Copy") {
                val all = CrashLog.read(this@MainActivity).orEmpty()
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("学 problems", all))
                android.widget.Toast.makeText(this@MainActivity, "Copied: paste it to Claude", android.widget.Toast.LENGTH_SHORT).show()
            })
            addView(button("Clear") {
                CrashLog.clear(this@MainActivity)
                refresh()
            }.apply { (layoutParams as LinearLayout.LayoutParams).leftMargin = (8 * dp).toInt() })
        })
        col.addView(problems)

        col.addView(heading("Your list"))
        codeIn = EditText(this).apply {
            hint = "List code or link from varie.lol/h"
            setText(Mine.code(this@MainActivity) ?: "")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            setTextColor(fg())
            setHintTextColor(muted())
        }
        col.addView(codeIn)
        col.addView(LinearLayout(this).apply {
            addView(button("Save") { saveCode() })
            addView(button("Sync now") { sync() }.apply {
                (layoutParams as LinearLayout.LayoutParams).leftMargin = (8 * dp).toInt()
            })
        })
        mine = text("", 14f)
        col.addView(mine)
        panelLine = text("", 13f)
        col.addView(panelLine)

        col.addView(heading("Colours"))
        val byAge = prefs.getBoolean(Prefs.BY_AGE, false)
        val levelKey = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        levelKey.addView(text("Highlight, on your characters: your level, how often you get it wrong", 13f, muted()))
        levelKey.addView(Legend(this, dark, listOf("New", "L1", "L2", "L3", "L4", "L5"), null, highlight = true) { Palette.level(it, dark) })
        val ageKey = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ageKey.addView(text("Highlight, on your characters: how long ago it became yours (added to your list)", 13f, muted()))
        ageKey.addView(Legend(this, dark, listOf("today", "3 days", "a week", "a month", "older"), null, highlight = true) { Palette.age(it) })
        levelKey.visibility = if (byAge) View.GONE else View.VISIBLE
        ageKey.visibility = if (byAge) View.VISIBLE else View.GONE
        col.addView(Switch(this).apply {
            text = "Highlight by age in your list instead of level"
            textSize = 16f
            setTextColor(fg())
            isChecked = byAge
            setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt())
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean(Prefs.BY_AGE, on).apply()
                levelKey.visibility = if (on) View.GONE else View.VISIBLE
                ageKey.visibility = if (on) View.VISIBLE else View.GONE
                renderApps(true)
            }
        })
        col.addView(levelKey)
        col.addView(ageKey)
        col.addView(text("Underline, on every character: ƒ, how common", 13f, muted()).apply { setPadding(0, (10 * dp).toInt(), 0, 0) })
        col.addView(Legend(this, dark, listOf("F1", "F2", "F3", "F4", "F5"), listOf("的", "们", "习", "璀", "璨")) {
            Palette.freq(it + 1, dark)
        })
        col.addView(text("F1 commonest … F5 rarest. Characters missing from the frequency list count as F5.", 13f, muted()))

        col.addView(heading("Data"))
        data = text("", 14f)
        col.addView(data)
        col.addView(button("Update from varie.lol/h") { update() })

        col.addView(heading("Apps seen (character boxes)"))
        col.addView(text("Tap an app to see what 学 has read in it.", 13f, muted()))
        apps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(apps)
        col.addView(LinearLayout(this).apply {
            addView(button("Export") { exportHistory() })
            addView(button("Clear") {
                Stats.clear(applicationContext)
                expanded.clear()
                renderApps(true)
            }.apply { (layoutParams as LinearLayout.LayoutParams).leftMargin = (8 * dp).toInt() })
        })
        col.addView(text(
            "The history keeps what was on screen together: each text, line or subtitle as seen, grouped by when " +
                "(a pause of over 2 minutes starts a new group). Export saves it all as a table (app, group, time, " +
                "text or picture, text) where you choose.",
            13f, muted(),
        ))

        col.addView(text(
            "Frequencies: jieba's dict.txt (MIT), via varie.lol/h. Nothing you read leaves the phone.", 12f, muted()
        ).apply { setPadding(0, (24 * dp).toInt(), 0, 0) })

        // Android 15 draws apps under the status and navigation bars: pad the page by them.
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            clipToPadding = false
            addView(col)
        })
        // The 学 sign in the status bar (and its buttons) is a notification: Android 13+ asks for it once.
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        Thread {
            if (!Freq.loaded) Freq.load(applicationContext)
            Mine.load(applicationContext)
            Stats.load(applicationContext)
            ui.post { refresh(); renderApps(true) }
        }.start()
    }

    /** Export: the system's "save as" picker, then the history written to the file chosen. */
    private fun exportHistory() {
        Stats.saveSoon(applicationContext)
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())
        @Suppress("DEPRECATION")
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/tab-separated-values")
                .putExtra(Intent.EXTRA_TITLE, "xue-seen-$day.tsv"),
            EXPORT,
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != EXPORT || resultCode != RESULT_OK || uri == null) return
        val text = Stats.export()
        Thread {
            val ok = runCatching {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            }.isSuccess
            ui.post {
                android.widget.Toast.makeText(
                    this, if (ok) "History exported" else "Couldn't write the file", android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        XueService.running?.let { StatusNote.show(it) }
    }

    override fun onResume() {
        super.onResume()
        ui.post(tick)
        // The first use of the day fetches your list and results; the saved copy serves the rest of the day.
        if (Mine.code(this) != null && Mine.stale(this)) sync()
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        super.onPause()
    }

    private fun refresh() {
        val on = XueService.running != null
        status.text = if (on) "● On" else "○ Off: turn on \"学 marks\" in Accessibility"
        status.setTextColor(if (on) Palette.freq(3, dark) else fg())
        enable.text = if (on) "Accessibility settings" else "Turn on in accessibility settings"

        data.text = if (!Freq.loaded) "Loading…" else
            "%,d characters with ƒ, %s copy".format(Freq.size, if (Freq.fromDownload) "downloaded" else "bundled")

        tapStatus?.let { t ->
            val want = Prefs.get(this).getBoolean(Prefs.TAP, false)
            t.text = when {
                !want -> ""
                !on -> "Tap mode starts when the service is on."
                XueService.running?.tapActive == true -> "● Tap mode is on."
                else -> "Tap mode is waiting for Android: turn \"学 marks\" off and on again in Accessibility settings."
            }
            t.setTextColor(if (XueService.running?.tapActive == true) Palette.freq(3, dark) else fg())
        }

        ocrStatus?.let { t ->
            val want = Prefs.get(this).getBoolean(Prefs.OCR, false)
            t.text = when {
                !want -> ""
                !on -> "OCR starts when the service is on."
                else -> XueService.running?.ocrStatus?.takeIf { it.isNotEmpty() }?.let { "● $it" } ?: "Starting…"
            }
        }

        val log = CrashLog.read(this)
        problems.visibility = if (log == null) View.GONE else View.VISIBLE
        if (log != null) {
            val entries = log.split("\n\n").filter { it.isNotBlank() }
            problemText.text = entries.first().lines().take(4).joinToString("\n") +
                if (entries.size > 1) "\n(+${entries.size - 1} earlier)" else ""
        }

        val pc = PanelSignIn.code(this)
        panelLine.text = panelNote ?: if (pc != null) {
            "● Panel signed in to $pc: words you add and answers you give there sync like in Chrome."
        } else {
            "Panel not signed in: it shows your data, but words added there stay in the panel. " +
                "Paste the \"Edit list\" link (with its key) to sign it in."
        }
        panelLine.setTextColor(if (pc != null && panelNote == null) Palette.freq(3, dark) else muted())

        val code = Mine.code(this)
        mine.text = when {
            code == null -> "Not set. In the quiz: person icon → account → share \"Edit list\" and paste that link here (it also signs the panel's quiz in to your list). \"Raw text\" or \"Word list\" work too (then the panel shows your data but can't add words)."
            Mine.syncedAt == 0L -> Mine.error?.let { "$code: $it" } ?: "$code: not synced yet"
            else -> buildString {
                append("$code: ${Mine.words} words")
                append(
                    if (Mine.statsCode == null) ", no results online yet (all New until you answer once in the quiz)"
                    else ", results for ${Mine.answered} characters"
                )
                append(" · synced ")
                append(DateUtils.getRelativeTimeSpanString(Mine.syncedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS))
                Mine.error?.let { append("\nLast try: $it") }
            }
        }

        renderApps(false)
    }

    /**
     * The apps seen, newest first. Each row opens (tap) to its characters, your own on their level's highlight.
     * Rebuilt only when something changed (or every 10 s for the "… ago"), so an open list can be read and scrolled.
     */
    private fun renderApps(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && Stats.version == appsVersion && now - appsAt < 10_000) return
        appsVersion = Stats.version
        appsAt = now
        apps.removeAllViews()
        val list = Stats.snapshot()
        if (list.isEmpty()) {
            apps.addView(text("None yet. Open an app with Chinese text, then come back.", 14f))
            return
        }
        for (a in list) {
            val open = a.pkg in expanded
            val ago = DateUtils.getRelativeTimeSpanString(a.lastSeen, now, DateUtils.SECOND_IN_MILLIS)
            val verdict = when {
                a.withBoxes == 0 -> "no boxes"
                a.withBoxes < a.blocks -> "some boxes"
                else -> "boxes ✓"
            }
            apps.addView(text(
                (if (open) "▾ " else "▸ ") + a.pkg + "\n   " + verdict + ": " + a.withBoxes + "/" + a.blocks +
                    " text blocks · " + a.entries.size + " lines in " + a.groups().size + " groups, " +
                    a.distinct() + " different characters · " + ago, 14f,
            ).apply {
                setPadding(0, (10 * dp).toInt(), 0, (6 * dp).toInt())
                setOnClickListener {
                    if (!expanded.remove(a.pkg)) expanded.add(a.pkg)
                    renderApps(true)
                }
            })
            if (open) apps.addView(historyView(a))
        }
    }

    /**
     * An app's history: the groups (what was on screen together), newest first, each under its date and time, with
     * its text as it was seen, one entry a line. Your characters are on their highlight, as on screen; entries read
     * from pictures (OCR, Lens) are blue. The latest [SHOWN_GROUPS] groups here; the export has them all.
     */
    private fun historyView(a: Stats.App): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * dp).toInt(), 0, 0, (10 * dp).toInt())
        }
        val byAge = Prefs.get(this).getBoolean(Prefs.BY_AGE, false)
        val when_ = java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.getDefault())
        val groups = a.groups().asReversed()
        for (g in groups.take(SHOWN_GROUPS)) {
            box.addView(text(when_.format(java.util.Date(g.first().time)), 12f, muted()).apply {
                setPadding(0, (8 * dp).toInt(), 0, 0)
            })
            val sb = android.text.SpannableStringBuilder()
            for (e in g) {
                val lineStart = sb.length
                var i = 0
                while (i < e.text.length) {
                    val cp = e.text.codePointAt(i)
                    val start = sb.length
                    sb.append(String(Character.toChars(cp)))
                    if (Stats.isHan(cp)) {
                        Mine.highlight(cp, dark, byAge)?.let { c ->
                            sb.setSpan(
                                android.text.style.BackgroundColorSpan(Color.argb(110, Color.red(c), Color.green(c), Color.blue(c))),
                                start, sb.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                    i += Character.charCount(cp)
                }
                if (e.picture) {
                    sb.setSpan(
                        android.text.style.ForegroundColorSpan(Palette.freq(3, dark)),
                        lineStart, sb.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                sb.append('\n')
            }
            box.addView(TextView(this).apply {
                text = sb.trimEnd()
                textSize = 18f
                setTextColor(fg())
                setLineSpacing(3 * dp, 1f)
                setTextIsSelectable(true)
            })
        }
        if (groups.size > SHOWN_GROUPS) {
            box.addView(text("${groups.size - SHOWN_GROUPS} older groups: in the export.", 12f, muted()))
        }
        return box
    }

    private fun saveCode() {
        val raw = codeIn.text.toString()
        val prefs = Prefs.get(this)
        if (raw.isBlank()) {
            prefs.edit().remove(Prefs.LIST_CODE).apply()
            Thread { Mine.clear(applicationContext); ui.post { refresh(); XueService.running?.refresh() } }.start()
            return
        }
        val code = Mine.extractCode(raw)
        if (code == null) {
            mine.text = "That isn't a list code: 8 letters/digits like AB12CD34, or a link with one."
            return
        }
        codeIn.setText(code)
        // The service, when on, syncs on this change itself; sync here too so the screen updates when it's off.
        prefs.edit().putString(Prefs.LIST_CODE, code).apply()
        sync()
        // The "Edit list" link also signs the panel's quiz in, now; its key stays on the phone.
        Mine.extractSync(raw)?.let { link ->
            panelNote = "Signing the panel's quiz in…"
            refresh()
            PanelSignIn.run(this, link) { err ->
                panelNote = if (err == null) null else "Couldn't sign the panel in: $err. Paste the link again to retry."
                refresh()
            }
        }
    }

    private fun sync() {
        mine.text = "Syncing…"
        Thread {
            Mine.sync(applicationContext)
            ui.post { refresh(); XueService.running?.refresh() }
        }.start()
    }

    private fun update() {
        data.text = "Downloading…"
        Thread {
            val err = Freq.download(applicationContext)
            ui.post {
                refresh()
                if (err != null) data.text = "Update failed: $err"
            }
        }.start()
    }

    private fun text(s: String, size: Float, color: Int = fg(), bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setPadding(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
    }

    private fun heading(s: String) = text(s, 13f, muted(), bold = true).apply {
        isAllCaps = true
        letterSpacing = 0.06f
        setPadding(0, (22 * dp).toInt(), 0, (6 * dp).toInt())
    }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s
        isAllCaps = false
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = (4 * dp).toInt() }
    }

    /** Swatches drawn the way the layer draws them: an underline, with a sample character when given. */
    private class Legend(
        context: Context,
        dark: Boolean,
        private val labels: List<String>,
        private val samples: List<String>?,
        private val highlight: Boolean = false,
        private val colorOf: (Int) -> Int,
    ) : View(context) {
        private val dp = resources.displayMetrics.density
        private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 26 * dp
            textAlign = Paint.Align.CENTER
            color = if (dark) Color.rgb(0xe6, 0xe8, 0xeb) else Color.rgb(0x1d, 0x21, 0x26)
        }
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 12 * dp
            textAlign = Paint.Align.CENTER
            color = if (dark) Color.rgb(0x9a, 0xa3, 0xad) else Color.rgb(0x5f, 0x68, 0x72)
        }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 3 * dp
        }
        private val box = Paint(Paint.ANTI_ALIAS_FLAG)
        private val lineY = (if (samples != null) 38 else 12) * dp

        init {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, ((if (samples != null) 64 else 40) * dp).toInt())
        }

        override fun onDraw(canvas: Canvas) {
            val n = labels.size
            val cell = width / n.toFloat()
            for (i in 0 until n) {
                val cx = cell * i + cell / 2
                samples?.let { canvas.drawText(it[i], cx, 30 * dp, glyph) }
                if (highlight) {
                    box.color = colorOf(i)
                    box.alpha = 96
                    canvas.drawRoundRect(cx - 11 * dp, lineY - 8 * dp, cx + 11 * dp, lineY + 4 * dp, 3 * dp, 3 * dp, box)
                } else {
                    line.color = colorOf(i)
                    line.alpha = 220
                    canvas.drawLine(cx - 10 * dp, lineY, cx + 10 * dp, lineY, line)
                }
                canvas.drawText(labels[i], cx, lineY + 20 * dp, label)
            }
        }
    }
}
