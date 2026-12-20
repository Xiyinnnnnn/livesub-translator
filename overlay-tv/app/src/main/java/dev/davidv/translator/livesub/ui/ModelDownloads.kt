package dev.davidv.translator.livesub.ui

import dev.davidv.translator.livesub.model.ModelManager
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** TV 首页用：把模型文件从 hf-mirror 下到 app 的模型目录（*.part → rename）。 */
internal suspend fun downloadCandidate(
    manager: ModelManager,
    c: ModelManager.Candidate,
    onProgress: (String, Float) -> Unit,
): Boolean {
    val dir = manager.dirOf(c.id)
    for (f in c.files) {
        val ok = downloadOne(f.url, File(dir, f.name), f.name, onProgress)
        if (!ok) return false
    }
    return true
}

private suspend fun downloadOne(
    url: String,
    dest: File,
    name: String,
    onProgress: (String, Float) -> Unit,
): Boolean = withContext(Dispatchers.IO) {
    dest.parentFile?.mkdirs()
    val tmp = File(dest.parentFile, name + ".part")
    try {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 60000
            instanceFollowRedirects = true
        }
        val length = conn.contentLength.toLong()
        conn.inputStream.use { ins ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(256 * 1024)
                var total = 0L
                var last = 0L
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                    if (total - last >= 256 * 1024) {
                        last = total
                        val f = if (length > 0) (total.toFloat() / length).coerceIn(0f, 1f) else 0f
                        withContext(Dispatchers.Main) { onProgress("${name} ${total / 1048576} MiB", f) }
                    }
                }
            }
        }
        conn.disconnect()
        if (!tmp.renameTo(dest)) {
            tmp.delete()
            return@withContext false
        }
        true
    } catch (t: Throwable) {
        tmp.delete()
        withContext(Dispatchers.Main) { onProgress("失败 ${t.message}", 0f) }
        false
    }
}

/** TV 模型弹窗用：单独下 Silero VAD（vad/silero_vad.onnx，必装）。 */
internal suspend fun downloadVad(
    manager: ModelManager,
    onProgress: (String, Float) -> Unit,
): Boolean = downloadOne(manager.vadDownload.url, manager.vadFile, manager.vadDownload.name, onProgress)
