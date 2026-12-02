package com.example.linkdownloader

import android.app.Application
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DownloadFormat { MP4, MP3 }

enum class DownloadStatus { WAITING, DOWNLOADING, CONVERTING, DONE, ERROR, CANCELLED }

data class DownloadUiState(
    val url: String = "",
    val format: DownloadFormat = DownloadFormat.MP4,
    val quality: String = "1080p",
    val isBusy: Boolean = false,
    val progress: Float = 0f,
    val status: DownloadStatus = DownloadStatus.WAITING,
    val message: String = "أدخل رابط الملف المباشر لبدء التحميل"
)

class DownloadViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(DownloadUiState())
    val state: StateFlow<DownloadUiState> = _state.asStateFlow()
    private val downloadManager =
        application.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    @Volatile
    private var activeDownloadId: Long? = null

    private var downloadJob: kotlinx.coroutines.Job? = null

    fun updateUrl(url: String) {
        _state.value = _state.value.copy(url = url)
    }

    fun selectFormat(format: DownloadFormat) {
        val quality = if (format == DownloadFormat.MP4) "1080p" else "320"
        _state.value = _state.value.copy(format = format, quality = quality)
    }

    fun selectQuality(quality: String) {
        _state.value = _state.value.copy(quality = quality)
    }

    fun startDownload() {
        val current = _state.value
        if (current.isBusy) return
        val uri = try {
            URI(current.url.trim()).also {
                require(it.scheme.equals("http", true) || it.scheme.equals("https", true))
                require(!it.host.isNullOrBlank())
            }
        } catch (_: Exception) {
            setError("يرجى إدخال رابط مباشر صالح يبدأ بـ http أو https")
            return
        }
        val host = uri.host.lowercase(Locale.ROOT).removePrefix("www.")
        if (host == "youtube.com" || host == "youtu.be" || host == "youtube-nocookie.com") {
            setError("هذا رابط صفحة وليس رابط ملف مباشر. أدخل رابط الملف مباشرة.")
            return
        }
        downloadJob = viewModelScope.launch {
            _state.value = current.copy(
                isBusy = true,
                progress = 0f,
                status = DownloadStatus.DOWNLOADING,
                message = "جارٍ بدء التحميل…"
            )
            val sourceName = downloadFileName(uri)
            try {
                val request = DownloadManager.Request(Uri.parse(current.url.trim()))
                    .setTitle("محمّل الروابط")
                    .setDescription("جارٍ تحميل الملف")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS,
                        sourceName
                    )
                val id = downloadManager.enqueue(request)
                activeDownloadId = id
                pollDownload(id)

                if (current.format == DownloadFormat.MP4) {
                    activeDownloadId = null
                    _state.value = _state.value.copy(
                        isBusy = false,
                        progress = 1f,
                        status = DownloadStatus.DONE,
                        message = "اكتمل التحميل، وحُفظ الملف في مجلد التنزيلات"
                    )
                } else {
                    convertToMp3(id, current.quality, sourceName)
                }
            } catch (cancelled: CancellationException) {
                FFmpegKit.cancel()
                activeDownloadId?.let { downloadManager.remove(it) }
                activeDownloadId = null
                _state.value = _state.value.copy(
                    isBusy = false,
                    status = DownloadStatus.CANCELLED,
                    message = "تم إلغاء التحميل"
                )
                throw cancelled
            } catch (exception: Exception) {
                activeDownloadId?.let { downloadManager.remove(it) }
                activeDownloadId = null
                _state.value = _state.value.copy(
                    isBusy = false,
                    status = DownloadStatus.ERROR,
                    message = exception.message ?: "حدث خطأ أثناء التحميل"
                )
            }
        }
    }

    fun cancelDownload() {
        if (!_state.value.isBusy) return
        activeDownloadId?.let { downloadManager.remove(it) }
        downloadJob?.cancel()
    }

    private suspend fun pollDownload(id: Long) {
        while (true) {
            val query = DownloadManager.Query().setFilterById(id)
            val cursor = downloadManager.query(query)
            val status: Int
            val downloaded: Long
            val total: Long
            cursor.use {
                if (!it.moveToFirst()) error("تعذّر العثور على مهمة التحميل")
                status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                downloaded = it.getLong(
                    it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                )
                total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                if (status == DownloadManager.STATUS_FAILED) {
                    val reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    error("فشل التحميل (رمز الخطأ $reason)")
                }
            }
            if (status == DownloadManager.STATUS_SUCCESSFUL) return
            if (status == DownloadManager.STATUS_PAUSED) {
                _state.value = _state.value.copy(message = "التحميل متوقف مؤقتًا…")
            } else if (status == DownloadManager.STATUS_RUNNING) {
                val progress = if (total > 0) downloaded.toFloat() / total else 0f
                _state.value = _state.value.copy(
                    progress = progress.coerceIn(0f, 1f),
                    message = "جارٍ تحميل الملف… ${(progress * 100).toInt()}٪"
                )
            } else {
                _state.value = _state.value.copy(message = "بانتظار بدء التحميل…")
            }
            delay(400)
        }
    }

    private suspend fun convertToMp3(id: Long, bitrate: String, sourceName: String) {
        val uri = downloadManager.getUriForDownloadedFile(id)
            ?: error("تعذّر فتح الملف الذي تم تنزيله")
        val cacheInput = File(getApplication<Application>().cacheDir, "source-$id")
        val cacheOutput = File(getApplication<Application>().cacheDir, "audio-$id.mp3")
        try {
            withContext(Dispatchers.IO) {
                getApplication<Application>().contentResolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { "تعذّر قراءة الملف الذي تم تنزيله" }
                    FileOutputStream(cacheInput).use { output -> input.copyTo(output) }
                }
            }
            val durationMs = withContext(Dispatchers.IO) {
                MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(cacheInput.absolutePath)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                }
            }
            _state.value = _state.value.copy(
                status = DownloadStatus.CONVERTING,
                message = "جارٍ تحويل الملف إلى MP3…",
                progress = 0f
            )
            val completion = CompletableDeferred<ReturnCode?>()
            FFmpegKit.executeWithArgumentsAsync(
                arrayOf(
                    "-y", "-i", cacheInput.absolutePath, "-vn", "-c:a", "libmp3lame",
                    "-b:a", "${bitrate}k", cacheOutput.absolutePath
                ),
                { session -> completion.complete(session.returnCode) },
                null,
                { statistics ->
                    if (durationMs > 0) {
                        val progress = (statistics.time.toFloat() / durationMs).coerceIn(0f, 1f)
                        _state.value = _state.value.copy(
                            progress = progress,
                            message = "جارٍ تحويل الملف إلى MP3… ${(progress * 100).toInt()}٪"
                        )
                    }
                }
            )
            if (completion.await()?.let { ReturnCode.isSuccess(it) } != true) {
                error("فشل التحويل؛ قد لا يتضمن إصدار FFmpeg ترميز libmp3lame")
            }
            saveMp3(cacheOutput, sourceName.substringBeforeLast('.') + ".mp3")
            downloadManager.remove(id)
            activeDownloadId = null
            _state.value = _state.value.copy(
                isBusy = false,
                progress = 1f,
                status = DownloadStatus.DONE,
                message = "اكتمل التحويل، وحُفظ ملف MP3 في مجلد التنزيلات"
            )
        } finally {
            cacheInput.delete()
            cacheOutput.delete()
        }
    }

    private suspend fun saveMp3(source: File, fileName: String) = withContext(Dispatchers.IO) {
        val context = getApplication<Application>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "audio/mpeg")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val destination = context.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                values
            ) ?: error("تعذّر إنشاء ملف MP3 في مجلد التنزيلات")
            try {
                context.contentResolver.openOutputStream(destination).use { output ->
                    requireNotNull(output) { "تعذّرت كتابة ملف MP3" }
                    source.inputStream().use { it.copyTo(output) }
                }
            } catch (exception: Exception) {
                context.contentResolver.delete(destination, null, null)
                throw exception
            }
        } else {
            val downloads = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS
            )
            if (!downloads.exists() && !downloads.mkdirs()) error("تعذّر الوصول إلى مجلد التنزيلات")
            val destination = File(downloads, fileName)
            source.copyTo(destination, overwrite = true)
            android.media.MediaScannerConnection.scanFile(
                context,
                arrayOf(destination.absolutePath),
                arrayOf("audio/mpeg"),
                null
            )
        }
    }

    private fun downloadFileName(uri: URI): String {
        val name = uri.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "download"
        return name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
    }

    private fun setError(message: String) {
        _state.value = _state.value.copy(
            isBusy = false,
            status = DownloadStatus.ERROR,
            message = message
        )
    }
}
