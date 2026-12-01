package lol.varie.xue

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.net.Uri
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * The quiz page of the panel, kept for the whole life of the app's process: the panel's window (PanelActivity) only
 * borrows it. So the page stays loaded when Android closes the panel in the background, and the service preloads it
 * a few seconds after it starts ([prewarm]), so a tap usually finds it ready and only moves it to the character.
 * A full load happens only the first time, when your list or results really changed (not signed in), after a new
 * sign-in, after a sentence, and in quiz mode.
 *
 * The quiz here can't use a passkey, so it gets your data from the app:
 * - your list: when the quiz isn't signed in it studies default_list.txt; that request is answered with your list
 *   file as the app last downloaded it (same format), so your words, their dates and meanings are there;
 * - your results: merged into the page's h.stats.v1 before its scripts run (item by item, the copy with more answers
 *   wins, as the quiz merges devices), so error rates and levels show.
 * Signed in with the "Edit list" link, the quiz syncs itself and this changes nothing it relies on.
 * Main thread only.
 */
object PanelWeb {
    const val QUIZ = "https://varie.lol/h/"

    /**
     * Every opening starts clean: the quiz keeps its last mode in its settings (h.settings.v1 "explore"), so after a
     * sentence (Quiz 句 sets "sent") a character would open in sentence mode too. This puts back the mode last used
     * for characters (random, shaped…, kept as xue.explore) and says "reset" when it had to.
     */
    private const val UNSENT = "(function(){try{var k='h.settings.v1',s=JSON.parse(localStorage.getItem(k)||'{}')||{};" +
        "if(s.explore==='sent'){var b=localStorage.getItem('xue.explore');if(b)s.explore=b;else delete s.explore;" +
        "localStorage.setItem(k,JSON.stringify(s));return 'reset';}" +
        "if(s.explore)localStorage.setItem('xue.explore',s.explore);else localStorage.removeItem('xue.explore');" +
        "return 'ok';}catch(e){return 'ok';}})()"

    private var web: WebView? = null
    private var wrapper: MutableContextWrapper? = null
    private lateinit var app: Context
    private var loaded = false
    private var pending: (() -> Unit)? = null
    private var statsScript: ScriptHandler? = null
    /** Mine.dataKey the page was given (Long.MIN_VALUE: none yet). */
    private var dataKey = Long.MIN_VALUE
    private var signedAt = -1L
    /** Loads so far: each one gets its own address, so it really loads. */
    private var loads = 0

    /** The page's view, made on first use. [context]: the window showing it now (or the app, when preloading). */
    @SuppressLint("SetJavaScriptEnabled")
    fun view(context: Context): WebView {
        app = context.applicationContext
        web?.let { w ->
            wrapper?.baseContext = context
            return w
        }
        val wrap = MutableContextWrapper(context)
        val w = WebView(wrap).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            // Lay the page out as Chrome does (its viewport tag: the screen's width), and never sideways-scrollable:
            // a page a pixel wider than the sheet made it slide left and right.
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            isHorizontalScrollBarEnabled = false
            webViewClient = object : WebViewClient() {
                // The quiz stays in the sheet; any other link opens in the browser.
                override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                    val u = req.url
                    if (u.host == "varie.lol" && (u.path ?: "").startsWith("/h")) return false
                    runCatching { app.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    return true
                }

                override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest) = ownList(req)

                override fun onPageFinished(view: WebView, url: String) {
                    loaded = true
                    pending?.let { p ->
                        pending = null
                        p()
                    }
                }
            }
        }
        // The quiz's service worker fetches the page's files itself: answer the list there too.
        runCatching {
            ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest) = ownList(request)
            })
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    w,
                    // The page and its full-screen layers (word picker, editors, stats…: each scrolls on its own), whose
                    // bottom bars can come out a pixel wider than a narrow screen (the quiz's buttons don't shrink).
                    "(function(){var s=document.createElement('style');s.textContent='html,#exportp,#editp,#statp," +
                        "#pickp,#optp,#ocrp,#svp,#snp,#sqp,#bkp,#chp,#wmp{overflow-x:hidden}';" +
                        "document.documentElement.appendChild(s);})();" + UNSENT + ";",
                    setOf("https://varie.lol"),
                )
            }
        }
        web = w
        wrapper = wrap
        return w
    }

    /** The panel's window is going: the page stays, held by the app instead of that window. */
    fun release() {
        (web?.parent as? android.view.ViewGroup)?.removeView(web)
        wrapper?.baseContext = app
    }

    /** Loads the quiz in the background (from the service), so the first tap finds it ready. */
    fun prewarm(context: Context) {
        if (web != null) return
        view(context.applicationContext)
        refreshData()
        if (!loaded) fresh()
    }

    /** Opens the quiz on a character, or on text from a selection. */
    fun open(context: Context, ch: String?, text: String?) {
        view(context)
        refreshData()
        if (text != null) share(text) else if (ch != null) show(ch)
    }

    /** New list or results (by content), or a new sign-in: hand them over, loading again only when it must. */
    private fun refreshData() {
        if (!Freq.loaded) Freq.load(app)
        if (Mine.words == 0) Mine.load(app)
        val key = Mine.dataKey
        if (key != dataKey) {
            val first = dataKey == Long.MIN_VALUE
            injectStats()
            dataKey = key
            // Signed in, the quiz has the same data online and syncs it itself: no reload for that.
            if (first || PanelSignIn.code(app) == null) loaded = false
        }
        // Signed in since the page was loaded (settings did it in its own WebView): load it again to pick it up.
        val at = Prefs.get(app).getLong(Prefs.PANEL_AT, 0)
        if (at != signedAt) {
            signedAt = at
            loaded = false
        }
    }

    private fun fresh(hash: String = "") {
        web?.loadUrl(QUIZ + "?n=" + (++loads) + hash)
    }

    /**
     * The quiz on [ch]. Normally its card: the page is opened plain and then moved to the character, which the
     * quiz shows as a card (a character in the address of a fresh load is asked as a question instead).
     * In quiz mode (settings) that question is what's wanted, so each one is a fresh load with it in the address.
     */
    private fun show(ch: String) {
        val w = web ?: return
        if (Prefs.get(app).getBoolean(Prefs.QUIZ, false)) {
            loaded = false
            pending = null
            fresh("#" + Uri.encode(ch))
            return
        }
        if (!loaded) {
            pending = { focus(ch) }
            // Already loading (the preload, say): wait for it instead of starting again.
            if (w.progress == 100 || w.url == null) fresh()
            return
        }
        // The page is open: if a sentence left it in sentence mode, reset that and load it again (the reset also
        // runs at the start of every load); else just move it to the character.
        w.evaluateJavascript(UNSENT) { r ->
            if (r?.contains("reset") == true) {
                loaded = false
                pending = { focus(ch) }
                fresh()
            } else {
                focus(ch)
            }
        }
    }

    /** Moves the open quiz to [ch] (its card), as soon as the page has started. */
    private fun focus(ch: String) {
        web?.evaluateJavascript(
            """
            (function f(n){
              try { if (own && (cur || shown)) { location.hash = encodeURIComponent(${jsString(ch)}); return; } } catch (e) {}
              if (n < 300) setTimeout(function(){ f(n + 1); }, 50);
            })(0);
            """.trimIndent(), null,
        )
    }

    /**
     * Text from a selection, handed to the quiz the way Android's Share gives it text (its "h-share" cache,
     * ?share=1). Its Quiz button is set to 句 (the text's sentences), which works even when every word is already in
     * your list; ‹ next to it switches back to words, and the quiz remembers that (in the panel only).
     */
    private fun share(text: String) {
        val js = "try { var k = 'h.settings.v1', s = JSON.parse(localStorage.getItem(k) || '{}') || {};" +
            " s.qQuiz = 's'; localStorage.setItem(k, JSON.stringify(s)); } catch (e) {}" +
            "caches.open('h-share').then(function(c){ return c.put('text', new Response(${jsString(text)})); })" +
            ".then(function(){ location.href = location.pathname + '?share=1'; });"
        if (loaded) {
            // The share load leaves the page on the shared text; the next character resets it (UNSENT).
            web?.evaluateJavascript(js, null)
        } else {
            pending = { web?.evaluateJavascript(js, null) }
            if (web?.progress == 100 || web?.url == null) fresh()
        }
    }

    /** The quiz's default_list.txt, answered with your list (when the app has one). */
    private fun ownList(req: WebResourceRequest): WebResourceResponse? {
        val u = req.url
        if (u.host != "varie.lol" || u.path != "/h/default_list.txt") return null
        val text = Mine.listText(app) ?: return null
        return WebResourceResponse(
            "text/plain", "utf-8", 200, "OK",
            mapOf("Cache-Control" to "no-store"),
            text.byteInputStream(Charsets.UTF_8),
        )
    }

    /** Your results into the page's storage before its own scripts read it (the next load on). */
    private fun injectStats() {
        val w = web ?: return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        statsScript?.remove()
        statsScript = null
        if (Mine.syncedAt == 0L) return
        val js = """
            (function(){try{
              var a = ${Mine.statsJson()}, k = 'h.stats.v1';
              var m = JSON.parse(localStorage.getItem(k) || '{}') || {};
              for (var x in a) { var l = m[x]; if (!l || ((l.r||0)+(l.w||0)) <= (a[x].r + a[x].w)) m[x] = a[x]; }
              localStorage.setItem(k, JSON.stringify(m));
            }catch(e){}})();
        """.trimIndent()
        statsScript = runCatching { WebViewCompat.addDocumentStartJavaScript(w, js, setOf("https://varie.lol")) }.getOrNull()
    }

    private fun jsString(s: String) = org.json.JSONObject.quote(s)
}
