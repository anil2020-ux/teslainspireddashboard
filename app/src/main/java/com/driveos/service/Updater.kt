package com.driveos.service

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.driveos.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL

data class Version(val code: Int, val name: String, val features: List<String>)

sealed interface UpdateStep {
    data object Offer : UpdateStep
    data class Downloading(val percent: Int) : UpdateStep
    data object NeedsPermission : UpdateStep
    data class Failed(val why: String) : UpdateStep
}

/**
 * Looks at the GitHub release each time DriveOS opens. The repo has to be public for this to work.
 * Android checks that an update is signed with the same key as the installed app before replacing it.
 */
object Updater {
    /** Versions newer than this one, newest first. Empty = up to date. */
    val news = MutableStateFlow<List<Version>>(emptyList())
    val showing = MutableStateFlow(false)
    val step = MutableStateFlow<UpdateStep>(UpdateStep.Offer)
    val status = MutableStateFlow("Not checked yet")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var checkedAt = 0L
    private var busy = false
    private var skipped = 0
    private var file: File? = null

    /** [asked] = the person tapped Check for updates. */
    fun check(asked: Boolean = false) {
        val now = System.currentTimeMillis()
        if (busy || (!asked && now - checkedAt < 5 * 60_000)) return
        busy = true; checkedAt = now
        if (asked) status.value = "Checking"
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { parse(open("whatsnew.json").inputStream.bufferedReader().use { it.readText() }) } }
            busy = false
            r.onSuccess { all ->
                val newer = all.filter { it.code > BuildConfig.VERSION_CODE }.sortedByDescending { it.code }
                news.value = newer
                status.value = if (newer.isEmpty()) "You have the newest version" else "Version ${newer.first().name} is ready"
                if (newer.isNotEmpty() && (asked || newer.first().code > skipped) && step.value !is UpdateStep.Downloading) {
                    step.value = UpdateStep.Offer
                    showing.value = true
                }
            }.onFailure {
                status.value = if (it is FileNotFoundException) "Can't see updates while the GitHub repo is private" else "Couldn't check. Is there internet?"
            }
        }
    }

    /** Asks again the next time DriveOS starts. */
    fun later() { skipped = news.value.firstOrNull()?.code ?: 0; showing.value = false }

    fun update(c: Context) {
        if (step.value is UpdateStep.Downloading) return
        file?.let { if (it.exists() && good(c, it)) { install(c, it); return } }
        step.value = UpdateStep.Downloading(0)
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { download(c) } }
            r.onSuccess { file = it; install(c, it) }
                .onFailure { step.value = UpdateStep.Failed("The download didn't finish. Check the internet and try again.") }
        }
    }

    /** Back from Android's permission screen. */
    fun resume(c: Context) {
        val f = file ?: return
        if (step.value is UpdateStep.NeedsPermission && c.packageManager.canRequestPackageInstalls()) install(c, f)
    }

    private fun download(c: Context): File {
        val dir = File(c.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val out = File(dir, "DriveOS.apk")
        val conn = open("DriveOS.apk")
        val total = conn.contentLength.toLong()
        conn.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var done = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    o.write(buf, 0, n); done += n
                    if (total > 0) step.value = UpdateStep.Downloading((done * 100 / total).toInt())
                }
            }
        }
        check(good(c, out)) { "Not a newer DriveOS" }
        return out
    }

    private fun good(c: Context, f: File): Boolean {
        val i = c.packageManager.getPackageArchiveInfo(f.path, 0) ?: return false
        return i.packageName == c.packageName && PackageInfoCompat.getLongVersionCode(i) > BuildConfig.VERSION_CODE
    }

    private fun install(c: Context, f: File) {
        if (!c.packageManager.canRequestPackageInstalls()) { step.value = UpdateStep.NeedsPermission; return }
        val uri = FileProvider.getUriForFile(c, c.packageName + ".files", f)
        try {
            c.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            step.value = UpdateStep.Offer
        } catch (_: Exception) { step.value = UpdateStep.Failed("This device won't let apps install updates") }
    }

    fun permissionIntent(c: Context) = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))

    /** The list that shipped inside this build. */
    fun history(c: Context): List<Version> = try { parse(c.assets.open("whatsnew.json").bufferedReader().use { it.readText() }) } catch (_: Exception) { emptyList() }

    private fun open(name: String): HttpURLConnection {
        val conn = (URL(BuildConfig.UPDATE_URL + "/" + name).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000; useCaches = false
            setRequestProperty("User-Agent", "DriveOS/${BuildConfig.VERSION_NAME}")
        }
        if (conn.responseCode == 404) throw FileNotFoundException(name)
        if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
        return conn
    }

    private fun parse(json: String): List<Version> {
        val a = JSONArray(json)
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val f = o.getJSONArray("features")
            Version(o.getInt("code"), o.getString("name"), (0 until f.length()).map { f.getString(it) })
        }
    }
}
