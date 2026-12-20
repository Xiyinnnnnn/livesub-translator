package dev.davidv.translator.livesub.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.davidv.translator.livesub.capture.RootCaptureClient
import dev.davidv.translator.livesub.model.ModelManager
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
    var font by remember { mutableStateOf(prefs.getInt("font_sp", 18)) }
    var threads by remember { mutableStateOf(prefs.getInt("asr_num_threads", 2)) }
    var refresh by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("") }
    var showModels by remember { mutableStateOf(false) }
    var showLangDialog by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val ok = importModels(context, manager, uris)
            status = if (ok) "已导入 ${uris.size} 个文件" else "有文件导入失败"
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
            val activeLangs = remember(activeId, refresh) { manager.allLangsOf(activeId) }
            val activeLang = remember(activeId, refresh) { manager.langOf(activeId) }
            Text("翻译语言", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (code in activeLangs) {
                    val sel = activeLang == code
                    val custom = !manager.isDefaultLang(activeId, code)
                    PillBtn(
                        text = ModelManager.langLabel(code),
                        bg = if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        fg = if (sel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        onLongClick = if (custom) {
                            {
                                manager.removeCustomLang(activeId, code)
                                if (activeLang == code) manager.setLang(activeId, manager.languagesOf(activeId).first())
                                refresh++
                            }
                        } else null,
                    ) {
                        manager.setLang(activeId, code)
                        refresh++
                    }
                }
                PillBtn("＋", MaterialTheme.colorScheme.surfaceVariant) { showLangDialog = true }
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
                valueRange = 12f..28f,
            )
            Text("识别线程数 ${threads}", style = MaterialTheme.typography.bodyMedium)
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
            Text("当前模型：${report.modelId}", style = MaterialTheme.typography.bodyMedium)
            CheckRow("VAD 语音检测", report.hasVad)
            CheckRow("ASR 识别模型", report.hasAsr)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PillBtn("管理模型", MaterialTheme.colorScheme.surfaceVariant) { showModels = true }
                PillBtn("导入文件", MaterialTheme.colorScheme.surfaceVariant) { picker.launch(arrayOf("*/*")) }
                PillBtn("↻", MaterialTheme.colorScheme.surfaceVariant) { refresh++ }
            }
            if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)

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
                        "Shizuku：不可用"
                    }
            }
            CheckRow(rootStatus, rootStatus.contains("已授权"))
            CheckRow(shizukuStatus, shizukuStatus.contains("已授权"))
            CheckRow(recordStatus, recordStatus.contains("已授权"))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PillBtn("请求 root", MaterialTheme.colorScheme.surfaceVariant) {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { RootCaptureClient.hasRoot() }
                        rootStatus = if (ok) "root：已授权" else "root：未授权"
                    }
                }
                PillBtn("请求 Shizuku", MaterialTheme.colorScheme.surfaceVariant) {
                    try {
                        when {
                            !Shizuku.pingBinder() -> shizukuStatus = "Shizuku：未运行"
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
                        shizukuStatus = "Shizuku：不可用"
                    }
                }
                PillBtn("请求录音权限", MaterialTheme.colorScheme.surfaceVariant) {
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                        recordStatus = "录音权限：已授权"
                    else recordPerm.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
    }

    if (showModels) {
        ModelManagerDialog(manager, onDismiss = { showModels = false; refresh++ })
    }
    if (showLangDialog) {
        LangAddDialog(manager, manager.selectedId, onAdd = { refresh++ }, onDismiss = { showLangDialog = false; refresh++ })
    }
}

@Composable
private fun PillBtn(
    text: String,
    bg: Color,
    fg: Color = MaterialTheme.colorScheme.onSurface,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val base = Modifier.clip(RoundedCornerShape(10.dp)).background(bg)
    val mod =
        if (onLongClick != null) {
            base.pointerInput(Unit) {
                detectTapGestures(onTap = { onClick() }, onLongPress = { onLongClick() })
            }
        } else {
            base.clickable { onClick() }
        }
    Box(modifier = mod.padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(text, color = fg, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun CheckRow(text: String, ok: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (ok) "☑" else "☐", color = if (ok) Color(0xFF4CAF50) else MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun LangAddDialog(manager: ModelManager, modelId: String, onAdd: () -> Unit, onDismiss: () -> Unit) {
    var tick by remember { mutableStateOf(0) }
    val have = remember(tick) { manager.allLangsOf(modelId) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新增翻译语言") },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                for (code in ModelManager.CUSTOM_LANG_CHOICES) {
                    val added = have.contains(code)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(
                            checked = added,
                            onCheckedChange = { on ->
                                if (on) manager.addCustomLang(modelId, code) else manager.removeCustomLang(modelId, code)
                                tick++
                                onAdd()
                            },
                        )
                        Text(ModelManager.langLabel(code), style = MaterialTheme.typography.bodyMedium)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
        confirmButton = { PillBtn("关闭", MaterialTheme.colorScheme.surfaceVariant, onClick = onDismiss) },
    )
}

@Composable
private fun ModelManagerDialog(manager: ModelManager, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val states = remember { mutableStateMapOf<String, String>() }
    val progress = remember { mutableStateMapOf<String, Float>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("字幕模型管理") },
        text = {
            Column(modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                val vadOk = remember(tick) { manager.vadFile.isFile }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Checkbox(checked = vadOk, onCheckedChange = null)
                    Column(Modifier.weight(1f)) {
                        Text("Silero VAD", style = MaterialTheme.typography.titleSmall)
                        Text("语音检测 · 2.3 MB", style = MaterialTheme.typography.bodySmall)
                    }
                    if (!vadOk) {
                        PillBtn("下载", MaterialTheme.colorScheme.primaryContainer) {
                            scope.launch {
                                states["vad"] = "下载中"
                                progress["vad"] = 0f
                                val ok = downloadOne(manager.vadDownload.url, manager.vadFile, manager.vadDownload.name) { msg, f ->
                                    states["vad"] = msg
                                    progress["vad"] = f
                                }
                                progress.remove("vad")
                                states["vad"] = if (ok) "完成" else "失败"
                                tick++
                            }
                        }
                    } else {
                        PillBtn("删除", MaterialTheme.colorScheme.surfaceVariant) {
                            manager.vadFile.delete()
                            tick++
                        }
                    }
                }
                if (progress.containsKey("vad")) {
                    LinearProgressIndicator(progress = { progress["vad"] ?: 0f }, modifier = Modifier.fillMaxWidth())
                }
                states["vad"]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                for (c in ModelManager.CANDIDATES) {
                    val dir = manager.dirOf(c.id)
                    val installed = remember(tick) { c.files.all { File(dir, it.name).isFile } }
                    val selected = remember(tick) { manager.selectedId == c.id }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Checkbox(
                            checked = selected,
                            onCheckedChange = { on ->
                                if (on) {
                                    manager.selectedId = c.id
                                    tick++
                                }
                            },
                        )
                        Column(Modifier.weight(1f)) {
                            Text(c.title, style = MaterialTheme.typography.titleSmall)
                            Text(c.subtitle, style = MaterialTheme.typography.bodySmall)
                        }
                        if (installed) {
                            PillBtn("删除", MaterialTheme.colorScheme.surfaceVariant) {
                                dir.deleteRecursively()
                                tick++
                            }
                        } else {
                            PillBtn("下载", MaterialTheme.colorScheme.primaryContainer) {
                                scope.launch {
                                    states[c.id] = "下载中"
                                    progress[c.id] = 0f
                                    val ok = downloadCandidate(manager, c) { msg, f ->
                                        states[c.id] = msg
                                        progress[c.id] = f
                                    }
                                    progress.remove(c.id)
                                    states[c.id] = if (ok) "完成" else "失败"
                                    tick++
                                }
                            }
                        }
                    }
                    if (progress.containsKey(c.id)) {
                        LinearProgressIndicator(progress = { progress[c.id] ?: 0f }, modifier = Modifier.fillMaxWidth())
                    }
                    states[c.id]?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
        confirmButton = { PillBtn("关闭", MaterialTheme.colorScheme.surfaceVariant, onClick = onDismiss) },
    )
}

internal suspend fun downloadOne(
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
