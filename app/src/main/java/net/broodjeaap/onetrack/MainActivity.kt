package net.broodjeaap.onetrack

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Bundle
import android.webkit.CookieManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.broodjeaap.onetrack.data.Update
import net.broodjeaap.onetrack.data.Updater
import net.broodjeaap.onetrack.refresh.syncAccountsNow
import net.broodjeaap.onetrack.ui.CarriersScreen
import net.broodjeaap.onetrack.ui.LoginScreen
import net.broodjeaap.onetrack.ui.ParcelListScreen
import net.broodjeaap.onetrack.ui.UpdateDialog
import net.broodjeaap.onetrack.ui.theme.OneTrackTheme

private const val PARCELS = "parcels"
private const val CARRIERS = "carriers"
private const val LOGIN = "login:" // + carrier id

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private var update by mutableStateOf<Update?>(null)

    /** Results of installing an update, see [Updater.install]. */
    private val installStatus = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION ->
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.let(::startActivity)
                // Success replaces this process; aborted is the user saying no.
                PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
                else -> {
                    val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"
                    Toast.makeText(context, "Update failed: $message", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val app = application as OneTrackApp
        registerReceiver(installStatus, IntentFilter(Updater.INSTALL_STATUS), RECEIVER_NOT_EXPORTED)
        if (savedInstanceState == null) lifecycleScope.launch { update = Updater.check() }
        setContent {
            OneTrackTheme {
                var screen by rememberSaveable { mutableStateOf(PARCELS) }
                val loginCarrier = if (screen.startsWith(LOGIN)) app.carriers.byId(screen.removePrefix(LOGIN)) else null
                when {
                    loginCarrier != null -> {
                        // Any way out of the login page checks the session; the check sets the logged-in state.
                        val leave = {
                            CookieManager.getInstance().flush()
                            syncAccountsNow(app, loginCarrier.id)
                            screen = CARRIERS
                        }
                        LoginScreen(carrier = loginCarrier, onDone = leave, onBack = leave)
                    }
                    screen == CARRIERS -> CarriersScreen(app, onBack = { screen = PARCELS }, onLogin = { screen = LOGIN + it.id })
                    else -> ParcelListScreen(app, onOpenCarriers = { screen = CARRIERS })
                }
                update?.let { UpdateDialog(it, install = { Updater.install(this@MainActivity, it) }, dismiss = { update = null }) }
            }
        }
    }

    /** Adding, archiving or deleting parcels can change the icon; switch it once the app is out of sight. */
    override fun onStop() {
        super.onStop()
        val app = application as OneTrackApp
        lifecycleScope.launch { updateLauncherIcon(app, app.repository.parcels.first()) }
    }

    override fun onDestroy() {
        unregisterReceiver(installStatus)
        super.onDestroy()
    }
}
