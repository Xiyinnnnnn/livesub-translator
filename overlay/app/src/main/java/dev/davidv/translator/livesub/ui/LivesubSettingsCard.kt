package dev.davidv.translator.livesub.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.davidv.translator.livesub.capture.RootCaptureClient
import dev.davidv.translator.livesub.model.ModelManager
import dev.davidv.translator.livesub.service.SubtitleService
import dev.davidv.translator.ui.components.AppCard
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import rikka.shizuku.Shizuku

/** 设置页里的“字幕”卡片：语言档位、透明度/字号、模型管理、采音授权（root / Shizuku）。 */
@Composable
fun LivesubSettingsCard() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("livesub_ui", Context.MODE_PRIVATE) }
    val manager = remember(context) { ModelManager(context) }
    var alpha by remember { mutableStateOf(prefs.getInt("bg_alpha", 88)) }
    var font by remember { mutableStateOf(prefs.getInt("font_sp", SubtitleOverlay.defaultFontSp(context))) }
    var threads by remember { mutableStateOf(prefs.getInt("asr_num_threads", 2)) }
    var refresh by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("") }
    var showModels by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val ok = importModels(context, manager, uris)
            status = if (ok) "已导入 ${uris.size} 个文件" else "有文件导入失败（检查文件名）"
            refresh++
        }
    }
    val report = remember(refresh) { manager.checkModels() }

    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "字幕",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            val activeId = remember(refresh) { manager.selectedId }
            val activeLangs = remember(activeId) { manager.languagesOf(activeId) }
            val activeLang = remember(activeId, refresh) { manager.langOf(activeId) }
            Text("翻译语言（当前模型 $activeId，悬浮窗 ⚙ 里也可改）", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (code in activeLangs) {
                    TextButton(onClick = {
                        manager.setLang(activeId, code)
                        refresh++
                    }) {
                        Text(
                            text = ModelManager.langLabel(code),
                            color = if (activeLang == code) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text("背景透明度 ${alpha}%", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = alpha.toFloat(),
                onValueChange = {
                    alpha = it.roundToInt()
                    prefs.edit().putInt("bg_alpha", alpha).apply()
                },
                valueRange = 0f..100f,
            )
            Text("字幕字号 ${font}sp", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = font.toFloat(),
                onValueChange = {
                    font = it.roundToInt()
                    prefs.edit().putInt("font_sp", font).apply()
                },
                valueRange = 12f..44f,
            )
            Text("识别线程数 ${threads}（默认 2；调高反而和翻译/采音抢核）", style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = threads.toFloat(),
                onValueChange = {
                    threads = it.roundToInt()
                    prefs.edit().putInt("asr_num_threads", threads).apply()
                },
                valueRange = 1f..4f,
                steps = 2,
            )

            Text(
                text = "字幕模型",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val vadMark = if (report.hasVad) "✓" else "✗"
            val asrMark = if (report.hasAsr) "✓" else "✗"
            Text("当前模型: ${report.modelId} · VAD $vadMark · ASR $asrMark")
            Text("目录: ${report.root.absolutePath}", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { showModels = true }) { Text("管理模型") }
                TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("导入文件") }
                TextButton(onClick = { refresh++ }) { Text("刷新") }
            }
            if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.bodySmall)
            }

            Text(
                text = "实时字幕（投影/TV 上无磁贴：在这里启停）",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            var overlayOk by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
            var running by remember { mutableStateOf(SubtitleService.isRunning) }
            Text(if (overlayOk) "悬浮窗：已授权" else "悬浮窗：未授权", style = MaterialTheme.typography.bodyMedium)
            Text(if (running) "字幕：运行中" else "字幕：未运行", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    if (!Settings.canDrawOverlays(context)) {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + context.packageName)
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } else {
                        ContextCompat.startForegroundService(
                            context,
                            Intent(context, SubtitleService::class.java)
                                .apply { action = SubtitleService.ACTION_START }
                        )
                        running = true
                    }
                }) { Text("启动字幕") }
                TextButton(onClick = {
                    context.startService(
                        Intent(context, SubtitleService::class.java)
                            .apply { action = SubtitleService.ACTION_STOP }
                    )
                    running = false
                }) { Text("停止字幕") }
                TextButton(onClick = {
                    overlayOk = Settings.canDrawOverlays(context)
                    running = SubtitleService.isRunning
                }) { Text("刷新状态") }
            }
            Text(
                text = "投影上：无 root/Shizuku 时由手机 adb 拉 helper 采音；内存紧张建议切 82 MB 的 Paraformer small。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = "采音授权（root 或 Shizuku 二选一）",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            var rootStatus by remember { mutableStateOf("root：检测中…") }
            var shizukuStatus by remember { mutableStateOf("Shizuku：检测中…") }
            val scope = rememberCoroutineScope()
            var recordStatus by remember { mutableStateOf("录音权限：检测中…") }
            val recordPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                recordStatus = if (granted) "录音权限：已授权" else "录音权限：被拒绝"
            }
            LaunchedEffect(Unit) {
                recordStatus =
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                        "录音权限：已授权" else "录音权限：未授权"
            }
            LaunchedEffect(Unit) {
                rootStatus = if (withContext(Dispatchers.IO) { RootCaptureClient.hasRoot() }) "root：已授权" else "root：未授权"
                shizukuStatus =
                    try {
                        when {
                            !Shizuku.pingBinder() -> "Shizuku：未运行"
                            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> "Shizuku：已授权"
                            else -> "Shizuku：未授权"
                        }
                    } catch (t: Throwable) {
                        "Shizuku：不可用（${t.message}）"
                    }
            }
            Text(rootStatus, style = MaterialTheme.typography.bodyMedium)
            Text(shizukuStatus, style = MaterialTheme.typography.bodyMedium)
            Text(recordStatus, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { RootCaptureClient.hasRoot() }
                        rootStatus = if (ok) "root：已授权" else "root：未授权（KernelSU 弹窗里允许本应用后生效）"
                    }
                }) { Text("请求 root") }
                TextButton(onClick = {
                    try {
                        when {
                            !Shizuku.pingBinder() -> shizukuStatus = "Shizuku：未运行（先用 adb/无线调试启动 Shizuku）"
                            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED ->
                                shizukuStatus = "Shizuku：已授权"
                            else -> {
                                Shizuku.addRequestPermissionResultListener { _, grantResult ->
                                    shizukuStatus =
                                        if (grantResult == PackageManager.PERMISSION_GRANTED) "Shizuku：已授权"
                                        else "Shizuku：被拒绝"
                                }
                                Shizuku.requestPermission(7788)
                                shizukuStatus = "Shizuku：等弹窗确认…"
                            }
                        }
                    } catch (t: Throwable) {
                        shizukuStatus = "Shizuku：调用失败（${t.message}）"
                    }
                }) { Text("请求 Shizuku") }
                TextButton(onClick = {
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                        recordStatus = "录音权限：已授权"
                    else recordPerm.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text("请求录音权限") }
            }
            Text(
                text = "采音自动选择：有 root 走 helper；无 root 走 Shizuku MediaProjection（需录音权限）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showModels) {
        ModelManagerDialog(manager, onDismiss = { showModels = false; refresh++ })
    }
}

@Composable
private fun ModelManagerDialog(manager: ModelManager, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val states = remember { mutableStateMapOf<String, String>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("字幕模型管理") },
        text = {
            Column(modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                val vadOk = remember(tick) { manager.vadFile.isFile }
                Text("Silero VAD（2.3 MB）: " + if (vadOk) "✓ 已安装" else "✗ 缺失")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!vadOk) {
                        TextButton(onClick = {
                            scope.launch {
                                states["vad"] = "下载中…"
                                val ok = downloadOne(manager.vadDownload.url, manager.vadFile, manager.vadDownload.name) { msg -> states["vad"] = msg }
                                states["vad"] = if (ok) "完成" else "失败"
                                tick++
                            }
                        }) { Text("下载 VAD") }
                    } else {
                        TextButton(onClick = { manager.vadFile.delete(); tick++ }) { Text("删除 VAD") }
                    }
                    states["vad"]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }

                for (c in ModelManager.CANDIDATES) {
                    val dir = manager.dirOf(c.id)
                    val installed = remember(tick) { c.files.all { File(dir, it.name).isFile } }
                    val selected = remember(tick) { manager.selectedId == c.id }
                    Text(
                        text = c.title + (if (selected) "（当前）" else ""),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(c.subtitle, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when {
                            installed -> {
                                if (!selected) {
                                    TextButton(onClick = { manager.selectedId = c.id; tick++ }) { Text("设为当前") }
                                }
                                TextButton(onClick = { dir.deleteRecursively(); tick++ }) { Text("删除") }
                            }
                            states[c.id] != "下载中…" -> {
                                TextButton(onClick = {
                                    scope.launch {
                                        states[c.id] = "下载中…"
                                        val ok = downloadCandidate(manager, c) { msg -> states[c.id] = msg }
                                        states[c.id] = if (ok) "完成" else "失败"
                                        tick++
                                    }
                                }) { Text("下载") }
                            }
                        }
                        states[c.id]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
                Text(
                    "模型来自 hf-mirror.com 的 sherpa-onnx 官方 ONNX 仓库；下完点“设为当前”即切换。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

private suspend fun downloadOne(
    url: String,
    dest: File,
    name: String,
    onProgress: (String) -> Unit,
): Boolean = withContext(Dispatchers.IO) {
    dest.parentFile?.mkdirs()
    val tmp = File(dest.parentFile, name + ".part")
    try {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 60000
            instanceFollowRedirects = true
        }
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
                    if (total - last >= 4 * 1024 * 1024) {
                        last = total
                        withContext(Dispatchers.Main) { onProgress("${name} ${total / 1048576} MiB") }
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
        withContext(Dispatchers.Main) { onProgress("失败 ${t.message}") }
        false
    }
}

private suspend fun downloadCandidate(
    manager: ModelManager,
    c: ModelManager.Candidate,
    onProgress: (String) -> Unit,
): Boolean {
    val dir = manager.dirOf(c.id)
    for (f in c.files) {
        val ok = downloadOne(f.url, File(dir, f.name), f.name, onProgress)
        if (!ok) return false
    }
    return true
}

private fun displayName(context: Context, uri: Uri): String? {
    var name: String? = null
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) name = c.getString(0)
        }
    } catch (_: Exception) {
    }
    return name ?: uri.lastPathSegment
}

/** 按文件名把选中的模型文件放进当前模型目录（VAO 固定 vad/）。 */
private fun importModels(context: Context, manager: ModelManager, uris: List<Uri>): Boolean {
    val dir = manager.dirOf(manager.selectedId)
    var ok = true
    for (uri in uris) {
        try {
            val name = displayName(context, uri) ?: continue
            val lower = name.lowercase()
            val dest: File? = when {
                lower.contains("silero") && lower.endsWith(".onnx") -> manager.vadFile
                lower.endsWith("tokens.txt") -> File(dir, "tokens.txt")
                lower.contains("encoder") && lower.endsWith(".onnx") -> File(dir, "encoder.onnx")
                lower.contains("decoder") && lower.endsWith(".onnx") -> File(dir, "decoder.onnx")
                lower.endsWith(".onnx") -> File(dir, "model.int8.onnx")
                else -> null
            }
            if (dest == null) continue
            dest.parentFile?.mkdirs()
            context.contentResolver.openInputStream(uri)?.use { ins ->
                dest.outputStream().use { outs -> ins.copyTo(outs) }
            }
        } catch (_: Exception) {
            ok = false
        }
    }
    return ok
}
