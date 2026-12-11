package app.multica.shell

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import androidx.core.content.FileProvider
import java.io.File
import java.net.URI
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

internal class Downloads(
    private val activity: Activity,
    private val openBrowser: (String) -> Unit
) {
    private class Item(val url: String, val filename: String, val mime: String,
        val origin: HttpsOrigin, val auth: Pair<String, BasicCredentials>?, val userAgent: String)

    private val worker = Executors.newSingleThreadExecutor()
    private var save: Item? = null
    private var busy = false
    private var generation = 0

    init {
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        File(activity.cacheDir, "downloads").listFiles()?.filter { !it.isFile && it.lastModified() < cutoff }
            ?.forEach { it.deleteRecursively() }
    }

    @Suppress("DEPRECATION")
    fun begin(url: String, userAgent: String, disposition: String?, suppliedMime: String?,
        origin: HttpsOrigin, auth: Pair<String, BasicCredentials>?) {
        val to = ServerAddress.originOf(url) ?: return activity.toast(R.string.download_unsupported)
        if (to != origin) return openBrowser(url)
        if (busy || save != null) return
        val mime = suppliedMime.orEmpty().substringBefore(';').lowercase()
            .takeIf { MIME.matches(it) } ?: "application/octet-stream"
        val name = URLUtil.guessFileName(url, disposition, mime)
            .replace(Regex("[\\x00-\\x1f\\x7f/\\\\]"), "_").trim().take(180)
            .takeUnless { it.isEmpty() || it == "." || it == ".." } ?: "attachment"
        val item = Item(url, name, mime, origin, auth, userAgent)
        AlertDialog.Builder(activity).setTitle(R.string.download_title).setMessage(name)
            .setPositiveButton(R.string.download_confirm) { _, _ -> fetch(item, null) }
            .setNeutralButton(R.string.download_save) { _, _ ->
                val started = runCatching {
                    activity.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = mime
                        putExtra(Intent.EXTRA_TITLE, name)
                    }, REQUEST)
                }.isSuccess
                if (started) save = item else activity.toast(R.string.download_failed)
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    fun onResult(request: Int, result: Int, data: Intent?): Boolean {
        if (request != REQUEST) return false
        val item = save
        save = null
        val uri = data?.data
        if (item != null && result == Activity.RESULT_OK && uri?.scheme == "content") {
            if (uri.authority != "${activity.packageName}.capture" && activity.checkUriPermission(uri,
                    android.os.Process.myPid(), android.os.Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED) fetch(item, uri)
            else activity.toast(R.string.download_failed)
        }
        return true
    }

    fun invalidate() {
        generation++
        save = null
    }

    fun close() {
        invalidate()
        worker.shutdownNow()
    }

    private fun fetch(item: Item, destination: Uri?) {
        if (busy || activity.isFinishing) return
        busy = true
        val version = generation
        activity.toast(R.string.download_progress)
        worker.execute {
            val base = File(activity.cacheDir, "downloads").apply { mkdirs() }
            val dir = File(base, java.util.UUID.randomUUID().toString())
            val target = File(dir, item.filename)
            val result = runCatching {
                check(dir.mkdir())
                downloadTo(item, target)
            }
            activity.runOnUiThread {
                busy = false
                val external = result.getOrNull()
                when {
                    version != generation || activity.isDestroyed -> dir.deleteRecursively()
                    result.isFailure -> { dir.deleteRecursively(); activity.toast(R.string.download_failed) }
                    external != null -> { dir.deleteRecursively(); openBrowser(external) }
                    destination == null -> openFile(target, item.mime)
                    else -> worker.execute {
                        val written = runCatching {
                            val out = activity.contentResolver.openOutputStream(destination, "wt") ?: error("No output")
                            out.use { output -> target.inputStream().use { it.copyTo(output) } }
                        }.isSuccess
                        dir.deleteRecursively()
                        activity.runOnUiThread {
                            if (version == generation) activity.toast(if (written) R.string.download_saved else R.string.download_failed)
                        }
                    }
                }
            }
        }
    }

    // The platform TLS verifier is used on every hop. Never copy web credentials into a browser intent.
    private fun downloadTo(item: Item, output: File): String? {
        var url = URI(item.url)
        repeat(6) {
            check(!Thread.currentThread().isInterrupted)
            val origin = ServerAddress.originOf(url.toString()) ?: error("Not HTTPS")
            if (origin != item.origin) return url.toASCIIString()
            val conn = url.toURL().openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("User-Agent", item.userAgent)
                CookieManager.getInstance().getCookie(url.toString())?.let { conn.setRequestProperty("Cookie", it) }
                // Do not shadow a server challenge or a different auth realm with a preemptive header.
                val status = conn.responseCode
                val realm = conn.getHeaderField("WWW-Authenticate")?.let { BASIC_REALM.find(it)?.groupValues?.get(1) }
                if (status == 401 && item.auth != null && realm == item.auth.first) {
                    val retry = url.toURL().openConnection() as HttpsURLConnection
                    try {
                        retry.instanceFollowRedirects = false
                        retry.useCaches = false
                        retry.connectTimeout = conn.connectTimeout
                        retry.readTimeout = conn.readTimeout
                        retry.setRequestProperty("User-Agent", item.userAgent)
                        CookieManager.getInstance().getCookie(url.toString())?.let { retry.setRequestProperty("Cookie", it) }
                        retry.setRequestProperty("Authorization", item.auth.second.header())
                        url = response(retry, url, output) ?: return null
                    } finally { retry.disconnect() }
                } else url = response(conn, url, output) ?: return null
            } finally { conn.disconnect() }
        }
        error("Too many redirects")
    }

    private fun response(conn: HttpsURLConnection, url: URI, output: File): URI? {
        val status = conn.responseCode
        if (status in 300..399) return url.resolve(conn.getHeaderField("Location") ?: error("Missing location"))
        check(status == 200)
        conn.inputStream.use { input ->
            output.outputStream().use { dest ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    check(!Thread.currentThread().isInterrupted)
                    val size = input.read(buffer)
                    if (size < 0) break
                    total += size
                    check(total <= 512L * 1024 * 1024)
                    dest.write(buffer, 0, size)
                }
            }
        }
        return null
    }

    private fun openFile(file: File, mime: String) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.capture", file)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { activity.startActivity(view) }.onFailure { activity.toast(R.string.viewer_missing) }
    }

    private companion object {
        const val REQUEST = 12
        val MIME = Regex("[a-z0-9.+_-]+/[a-z0-9.+_-]+")
        val BASIC_REALM = Regex("^Basic\\s+realm\\s*=\\s*\"([^\"]*)\"", RegexOption.IGNORE_CASE)
    }
}
