package app.multica.shell

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import androidx.core.content.FileProvider
import java.io.File

class CaptureProvider : FileProvider()

internal class Uploads(private val activity: Activity, private val isCurrentPage: () -> Boolean) {
    private var callback: ValueCallback<Array<Uri>>? = null
    private var capture: Pair<File, Uri>? = null
    private var inFlight = false
    private var dialog: AlertDialog? = null
    private var multiple = false
    private val provider = "${activity.packageName}.capture"

    init {
        val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        File(activity.cacheDir, "camera").listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    @Suppress("DEPRECATION") // WebView callback is deliberately not restored after activity/process death.
    fun choose(result: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
        if (inFlight || !isCurrentPage()) {
            result.onReceiveValue(null)
            return true
        }
        cancel()
        callback = result
        multiple = params.mode == FileChooserParams.MODE_OPEN_MULTIPLE
        val types = params.acceptTypes.flatMap { it.split(',') }.map { it.trim() }
            .mapNotNull { s ->
                if (s.startsWith('.')) android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(s.drop(1).lowercase())
                else s.takeIf { '/' in it }
            }.distinct()
        val photoTypes = listOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/gif", "image/bmp")
        val photos = types.isEmpty() || types.any { it == "*/*" || it.startsWith("image/") }
        val camera = photos && (types.isEmpty() || types.any { it in listOf("*/*", "image/*", "image/jpeg") })
        val choices = buildList {
            if (photos) add(R.string.upload_photos)
            add(R.string.upload_files)
            if (camera) add(R.string.upload_camera)
        }
        val files = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = types.singleOrNull() ?: "*/*"
            if (types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        }
        fun pick(which: Int) {
            if (which == R.string.upload_camera) {
                val launch = runCatching {
                    val dir = File(activity.cacheDir, "camera").apply { mkdirs() }
                    val file = File.createTempFile("photo-", ".jpg", dir)
                    val uri = FileProvider.getUriForFile(activity, provider, file)
                    capture = file to uri
                    start(Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                        putExtra(MediaStore.EXTRA_OUTPUT, uri)
                        clipData = ClipData.newRawUri("photo", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    })
                }.getOrDefault(false)
                if (launch) return
            } else if (which == R.string.upload_photos) {
                val acceptedPhotos = types.filter { it.startsWith("image/") }
                val commonType = acceptedPhotos.singleOrNull() ?: "image/*"
                if (Build.VERSION.SDK_INT >= 33 && (Build.VERSION.SDK_INT >= 34 || !multiple)) {
                    val picker = Intent(MediaStore.ACTION_PICK_IMAGES).setType(commonType)
                    if (multiple) picker.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit())
                    if (start(picker)) return
                }
                val gallery = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = commonType
                    if (acceptedPhotos.size > 1 && acceptedPhotos.any { it in photoTypes }) {
                        putExtra(Intent.EXTRA_MIME_TYPES, acceptedPhotos.toTypedArray())
                    }
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
                }
                if (start(gallery)) return
            } else if (start(files)) return
            cancel()
            activity.toast(R.string.upload_unavailable)
        }
        if (params.isCaptureEnabled && camera && !multiple) pick(R.string.upload_camera)
        else dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.upload_title)
            .setItems(choices.map { activity.getText(it) }.toTypedArray()) { _, index -> pick(choices[index]) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> cancel() }
            .setOnCancelListener { cancel() }
            .show()
        return true
    }

    @Suppress("DEPRECATION")
    private fun start(intent: Intent): Boolean = runCatching {
        activity.startActivityForResult(intent, REQUEST)
        inFlight = true
    }.isSuccess

    fun onResult(request: Int, result: Int, data: Intent?): Boolean {
        if (request != REQUEST) return false
        inFlight = false
        val photo = capture
        capture = null
        photo?.let { activity.revokeUriPermission(it.second, Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val picked = if (result != Activity.RESULT_OK || callback == null || !isCurrentPage()) emptyList()
            else if (photo != null) listOfNotNull(photo.second.takeIf { photo.first.length() > 0 })
            else buildList {
                data?.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(::add)
                }
                data?.data?.let(::add)
            }.distinct().let { if (multiple) it else it.take(1) }.filter(::isGrantedContent)
        if (picked.isEmpty()) {
            photo?.first?.delete()
            if (result == Activity.RESULT_OK && callback != null) activity.toast(R.string.upload_denied)
        }
        val receiver = callback
        callback = null
        receiver?.onReceiveValue(picked.toTypedArray().takeIf { it.isNotEmpty() })
        return true
    }

    private fun isGrantedContent(uri: Uri): Boolean {
        if (uri.scheme != "content" || uri.authority.isNullOrBlank() || uri.authority == provider) return false
        return activity.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    fun cancel() {
        dialog?.dismiss()
        dialog = null
        val receiver = callback
        callback = null
        receiver?.onReceiveValue(null)
    }

    private companion object {
        const val REQUEST = 11
    }
}
