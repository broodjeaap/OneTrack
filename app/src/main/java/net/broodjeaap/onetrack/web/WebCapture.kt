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
import org.json.JSONObject

/**
 * Loads a carrier's page in an off-screen WebView and returns the body of the first
 * XHR/fetch response the page itself makes whose URL matches `responseUrl` and whose body passes `accept`.
 * The app never calls carrier endpoints directly; the page does, as in a normal browser.
 * Cookies and storage are shared with the in-app login WebView, so account pages see the user's session.
 */
class WebCapture(private val context: Context) {
    private val mutex = Mutex()

    /** @param loggedOutUrl a page navigation matching this means there is no session: fails with [NotLoggedInException]. */
    suspend fun capture(
        pageUrl: String,
        origin: String,
        responseUrl: Regex,
        accept: (String) -> Boolean = { true },
        loggedOutUrl: Regex? = null,
        timeoutMillis: Long = 30_000,
    ): String = mutex.withLock {
        withContext(Dispatchers.Main) {
            withTimeout(timeoutMillis) { captureOnMain(pageUrl, origin, responseUrl, accept, loggedOutUrl) }
        }
    }

    private suspend fun captureOnMain(
        pageUrl: String,
        origin: String,
        responseUrl: Regex,
        accept: (String) -> Boolean,
        loggedOutUrl: Regex?,
    ): String {
        check(
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
                WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) { "System WebView too old" }

        val webView = WebView(context)
        try {
            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.layout(0, 0, 1080, 2400) // give the SPA a real viewport while unattached

            val result = CompletableDeferred<String>()
            // Without a client, redirects would be handed to the system browser.
            webView.webViewClient = object : WebViewClient() {
                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                    if (loggedOutUrl?.containsMatchIn(url) == true) result.completeExceptionally(NotLoggedInException())
                }
            }
            WebViewCompat.addWebMessageListener(webView, "oneTrack", setOf(origin)) { _, message, _, _, _ ->
                message.data?.takeIf(accept)?.let { result.complete(it) }
            }
            WebViewCompat.addDocumentStartJavaScript(webView, captureScript(responseUrl), setOf(origin))
            webView.loadUrl(pageUrl)
            return result.await()
        } finally {
            webView.stopLoading()
            webView.destroy()
        }
    }

    private fun captureScript(pattern: Regex): String = CAPTURE_SCRIPT.replace("%PATTERN%", JSONObject.quote(pattern.pattern))

    private companion object {
        const val CAPTURE_SCRIPT = """
(function () {
  if (window.__oneTrackHooked) return;
  window.__oneTrackHooked = true;
  // Keep our own reference: page scripts (PostNL's bot protection) null the injected global later.
  var bridge = window.oneTrack;
  var PATTERN = new RegExp(%PATTERN%);
  function send(url, body) {
    if (url && PATTERN.test(String(url)) && typeof body === 'string') { try { bridge.postMessage(body); } catch (e) {} }
  }
  var origFetch = window.fetch;
  if (origFetch) {
    window.fetch = function () {
      return origFetch.apply(this, arguments).then(function (resp) {
        if (PATTERN.test(resp.url)) resp.clone().text().then(function (t) { send(resp.url, t); }, function () {});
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
