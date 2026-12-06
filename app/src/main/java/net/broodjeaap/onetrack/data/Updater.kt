package net.broodjeaap.onetrack.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.broodjeaap.onetrack.BuildConfig
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A build on GitHub newer than the one running. */
class Update(val commit: String, val apkUrl: String, val notes: String)

/**
 * Finds and installs the build CI publishes as the GitHub release `latest` on every push (see
 * .github/workflows/build-apk.yml). Only CI builds know their repository and commit; other builds
 * never find an update.
 */
object Updater {
    const val INSTALL_STATUS = "net.broodjeaap.onetrack.INSTALL_STATUS"

    /** Null when up to date, not a CI build, or GitHub can't be reached. */
    suspend fun check(): Update? {
        if (BuildConfig.GITHUB_REPOSITORY.isEmpty() || BuildConfig.COMMIT.isEmpty()) return null
        return withContext(Dispatchers.IO) {
            try {
                val connection = open("https://api.github.com/repos/${BuildConfig.GITHUB_REPOSITORY}/releases/tags/latest")
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                try {
                    // 404 also while CI is replacing the release.
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
                    val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                    val commit = release.getString("target_commitish")
                    val assets = release.getJSONArray("assets")
                    val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name") == "onetrack.apk" }
                    // `latest` is always the newest push, so any other commit is newer than this build.
                    if (apk == null || commit == BuildConfig.COMMIT) null
                    else Update(commit, apk.getString("browser_download_url"), release.optString("body"))
                } finally {
                    connection.disconnect()
                }
            } catch (_: IOException) {
                null
            } catch (_: JSONException) {
                null
            }
        }
    }

    /**
     * Downloads the APK into an install session and commits it; Android then reports to
     * [INSTALL_STATUS], first asking for the user's confirmation.
     */
    suspend fun install(context: Context, update: Update) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        installer.openSession(id).use { session ->
            try {
                val connection = open(update.apkUrl) // redirects to GitHub's download host
                try {
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
                    session.openWrite("onetrack.apk", 0, connection.contentLengthLong).use { out ->
                        connection.inputStream.use { it.copyTo(out) }
                        session.fsync(out)
                    }
                } finally {
                    connection.disconnect()
                }
                // The download itself doesn't stop for cancellation; don't install what the user called off.
                ensureActive()
                val status = PendingIntent.getBroadcast(
                    context, id, Intent(INSTALL_STATUS).setPackage(context.packageName),
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                session.commit(status.intentSender)
            } catch (e: Throwable) {
                session.abandon()
                throw e
            }
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
    }
}
