package net.broodjeaap.onetrack.web

import android.content.Context
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray

/** A response the page is expected to fetch: URL pattern, plus a body check when several responses share a URL. */
class Wanted(val url: Regex, val accept: (String) -> Boolean = { true })

/**
 * Loads a carrier's page in an off-screen WebView and returns, per [Wanted], the body of the first
 * XHR/fetch response the page itself makes that matches it.
 * The app never calls carrier endpoints directly; the page does, as in a normal browser.
 * Cookies and storage are shared with the in-app login WebView, so account pages see the user's session.
 */
class WebCapture(private val context: Context) {
    private val mutex = Mutex()

    /** @param loggedOutUrl a page navigation matching this means there is no session: fails with [NotLoggedInException]. */
    suspend fun capture(
        pageUrl: String,
        origin: String,
        wanted: List<Wanted>,
        loggedOutUrl: Regex? = null,
        timeoutMillis: Long = 30_000,
    ): List<String> = mutex.withLock {
        withContext(Dispatchers.Main) {
            withTimeout(timeoutMillis) { captureOnMain(pageUrl, origin, wanted, loggedOutUrl) }
        }
    }

    /**
     * For server-rendered pages: loads [pageUrl] and returns the JSON value of [script] once a page has
     * finished loading. [script] evaluates to null on pages it does not recognize (e.g. interstitials).
     */
    suspend fun extract(pageUrl: String, script: String, loggedOutUrl: Regex? = null, timeoutMillis: Long = 30_000): String =
        mutex.withLock {
            withContext(Dispatchers.Main) {
                withTimeout(timeoutMillis) {
                    val webView = newWebView()
                    try {
                        webView.settings.blockNetworkImage = true // only the markup is read
                        val result = CompletableDeferred<String>()
                        webView.webViewClient = object : WebViewClient() {
                            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                                if (loggedOutUrl?.containsMatchIn(url) == true) result.completeExceptionally(NotLoggedInException())
                            }

                            override fun onPageFinished(view: WebView, url: String) {
                                view.evaluateJavascript(script) { if (it != null && it != "null") result.complete(it) }
                            }
                        }
                        webView.loadUrl(pageUrl)
                        result.await()
                    } finally {
                        webView.stopLoading()
                        webView.destroy()
                    }
                }
            }
        }

    /** Loads [url] until a page finished loading: for endpoints that act on the session, like a logout. */
    suspend fun visit(url: String) {
        extract(url, "true")
    }

    private fun newWebView() = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        layout(0, 0, 1080, 2400) // give the SPA a real viewport while unattached
    }

    private suspend fun captureOnMain(pageUrl: String, origin: String, wanted: List<Wanted>, loggedOutUrl: Regex?): List<String> {
        check(
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
                WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) { "System WebView too old" }

        val webView = newWebView()
        try {
            val bodies = arrayOfNulls<String>(wanted.size)
            val result = CompletableDeferred<List<String>>()
            // Without a client, redirects would be handed to the system browser.
            webView.webViewClient = object : WebViewClient() {
                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                    if (loggedOutUrl?.containsMatchIn(url) == true) result.completeExceptionally(NotLoggedInException())
                }
            }
            // Messages are "<index>\n<body>", index into [wanted].
            WebViewCompat.addWebMessageListener(webView, "oneTrack", setOf(origin)) { _, message, _, _, _ ->
                val data = message.data ?: return@addWebMessageListener
                val i = data.substringBefore('\n').toIntOrNull() ?: return@addWebMessageListener
                val body = data.substringAfter('\n')
                if (bodies[i] == null && wanted[i].accept(body)) bodies[i] = body
                if (bodies.all { it != null }) result.complete(bodies.map { it!! })
            }
            WebViewCompat.addDocumentStartJavaScript(webView, captureScript(wanted), setOf(origin))
            webView.loadUrl(pageUrl)
            return result.await()
        } finally {
            webView.stopLoading()
            webView.destroy()
        }
    }

    private fun captureScript(wanted: List<Wanted>): String =
        CAPTURE_SCRIPT.replace("%PATTERNS%", JSONArray(wanted.map { it.url.pattern }).toString())

    private companion object {
        const val CAPTURE_SCRIPT = """
(function () {
  if (window.__oneTrackHooked) return;
  window.__oneTrackHooked = true;
  // Keep our own reference: page scripts (PostNL's bot protection) null the injected global later.
  var bridge = window.oneTrack;
  var PATTERNS = %PATTERNS%.map(function (p) { return new RegExp(p); });
  function send(url, body) {
    if (!url || typeof body !== 'string') return;
    for (var i = 0; i < PATTERNS.length; i++) {
      if (PATTERNS[i].test(String(url))) { try { bridge.postMessage(i + '\n' + body); } catch (e) {} }
    }
  }
  function wanted(url) { return PATTERNS.some(function (p) { return p.test(String(url)); }); }
  var origFetch = window.fetch;
  if (origFetch) {
    window.fetch = function () {
      return origFetch.apply(this, arguments).then(function (resp) {
        if (wanted(resp.url)) resp.clone().text().then(function (t) { send(resp.url, t); }, function () {});
        return resp;
      });
    };
  }
  var origOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function () {
    this.addEventListener('load', function () {
      if (this.responseType === '' || this.responseType === 'text') send(this.responseURL, this.responseText);
      else if (this.responseType === 'json') send(this.responseURL, JSON.stringify(this.response));
    });
    return origOpen.apply(this, arguments);
  };
})();
"""
    }
}

class NotLoggedInException : Exception("Not logged in")
