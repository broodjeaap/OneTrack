package net.broodjeaap.onetrack.ui

import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import net.broodjeaap.onetrack.carrier.Carrier

/**
 * The carrier's own account page in a visible WebView. Its session (cookies, storage) is shared with the
 * hidden WebViews that sync the account later. [onDone] = user says they are logged in.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(carrier: Carrier, onDone: () -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(carrier.displayName) },
                navigationIcon = { BackButton(onBack) },
                actions = { TextButton(onClick = onDone) { Text("Done") } },
            )
        },
    ) { innerPadding ->
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    // AndroidView defaults to WRAP_CONTENT, which makes WebView report 0 for CSS vh units
                    // (PostNL's cookie dialog then collapses to 0px behind a blocking overlay).
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = WebViewClient() // keep login redirects inside the app
                    loadUrl(requireNotNull(carrier.accountUrl))
                }
            },
            onRelease = { it.destroy() },
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding().fillMaxSize(),
        )
    }
}
