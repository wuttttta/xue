package lol.varie.xue

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * The character's panel: a sheet over the bottom of the screen showing the quiz at varie.lol/h on that character
 * (or a selection). The page itself lives in [PanelWeb] and outlives this window, so it stays loaded. A tap above
 * the sheet or Back hides it (the task goes to the back).
 */
class PanelActivity : Activity() {
    companion object {
        const val EXTRA_CHAR = "char"
        /** Text from a selection: opened as the quiz opens text shared to it (search, its words to pick). */
        const val EXTRA_TEXT = "text"
        /** The sheet's height as a share of the screen: the range the handle can drag it in. */
        const val MIN_SHARE = 0.3f
        const val MAX_SHARE = 0.95f
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        val dark = Palette.isDark(this)

        val root = FrameLayout(this)
        root.addView(View(this).apply {
            setBackgroundColor(Color.argb(90, 0, 0, 0))
            setOnClickListener { hide() }
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val sheetBg = if (dark) Color.rgb(0x16, 0x18, 0x1c) else Color.WHITE
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(sheetBg)
                cornerRadii = floatArrayOf(18 * dp, 18 * dp, 18 * dp, 18 * dp, 0f, 0f, 0f, 0f)
            }
            clipToOutline = true
            isClickable = true // taps on the sheet's edge don't fall through to the scrim
        }
        // A grab handle: drag it to make the sheet taller or shorter (remembered); a tap hides the sheet.
        sheet.addView(FrameLayout(this).apply {
            addView(View(this@PanelActivity).apply {
                background = GradientDrawable().apply {
                    setColor(if (dark) Color.rgb(0x4a, 0x50, 0x58) else Color.rgb(0xc8, 0xcd, 0xd3))
                    cornerRadius = 2 * dp
                }
            }, FrameLayout.LayoutParams((36 * dp).toInt(), (4 * dp).toInt(), Gravity.CENTER))
            contentDescription = "Drag to resize, tap to close"
            setOnTouchListener(Resizer(sheet))
        }, LinearLayout.LayoutParams(MATCH_PARENT, (28 * dp).toInt()))

        val web = PanelWeb.view(this)
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.setBackgroundColor(sheetBg)
        sheet.addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        val share = Prefs.get(this).getFloat(Prefs.PANEL_HEIGHT, 0.72f).coerceIn(MIN_SHARE, MAX_SHARE)
        val h = (resources.displayMetrics.heightPixels * share).toInt()
        root.addView(sheet, FrameLayout.LayoutParams(MATCH_PARENT, h, Gravity.BOTTOM))
        // Android 15 draws apps under the navigation bar: keep the quiz above it, and above the keyboard.
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bottom = if (android.os.Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(android.view.WindowInsets.Type.navigationBars() or android.view.WindowInsets.Type.ime()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            sheet.setPadding(0, 0, 0, bottom)
            insets
        }
        setContentView(root)

        open(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    private fun open(intent: Intent?) {
        val ch = intent?.getStringExtra(EXTRA_CHAR)
        val text = intent?.getStringExtra(EXTRA_TEXT)
        if (ch == null && text == null) return
        PanelWeb.open(this, ch, text)
    }

    override fun onDestroy() {
        // The page stays loaded for the next opening; only this window goes.
        PanelWeb.release()
        super.onDestroy()
    }

    /** The handle's touches: a drag sets the sheet's height (saved when let go), a tap without moving hides it. */
    private inner class Resizer(private val sheet: View) : View.OnTouchListener {
        private var startY = 0f
        private var startH = 0
        private var moved = false

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: android.view.MotionEvent): Boolean {
            val screen = resources.displayMetrics.heightPixels
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startY = e.rawY
                    startH = sheet.height
                    moved = false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - startY
                    if (moved || kotlin.math.abs(dy) > android.view.ViewConfiguration.get(v.context).scaledTouchSlop) {
                        moved = true
                        val lp = sheet.layoutParams
                        lp.height = (startH - dy).toInt().coerceIn((screen * MIN_SHARE).toInt(), (screen * MAX_SHARE).toInt())
                        sheet.layoutParams = lp
                    }
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if (moved) {
                        Prefs.get(this@PanelActivity).edit()
                            .putFloat(Prefs.PANEL_HEIGHT, sheet.layoutParams.height.toFloat() / screen).apply()
                    } else {
                        hide()
                    }
                }
            }
            return true
        }
    }

    private fun hide() {
        moveTaskToBack(true)
        // Words just added in the panel: fetch the list again so they get their colour soon.
        XueService.running?.syncSoon()
    }

    override fun onStop() {
        super.onStop()
        // Gone from the screen however it left (Back, a tap above, Home): Lens, if open, comes back.
        XueService.running?.onPanelHidden()
    }

    @Deprecated("Back hides the sheet; the page stays loaded for the next character.")
    override fun onBackPressed() {
        hide()
    }
}
