package dev.davidv.translator.livesub.ui

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.davidv.translator.livesub.capture.RootCaptureClient
import dev.davidv.translator.livesub.model.ModelManager
import dev.davidv.translator.ui.components.AppCard
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import kotlin.math.roundToInt

/** 设置页里的“字幕”卡片：语言档位、透明度/字号（与悬浮窗同一份 SharedPreferences）、字幕模型管理。 */
@Composable
fun LivesubSettingsCard() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("livesub_ui", Context.MODE_PRIVATE) }
    var lang by remember { mutableStateOf(prefs.getString("lang", "en") ?: "en") }
    var alpha by remember { mutableStateOf(prefs.getInt("bg_alpha", 88)) }
    var font by remember { mutableStateOf(prefs.getInt("font_sp", 18)) }
    var refresh by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val ok = importModels(context, uris)
            status = if (ok) "已导入 ${uris.size} 个文件" else "有文件导入失败（检查文件名）"
            refresh++
        }
    }
    val report = remember(refresh) { ModelManager(context).checkModels() }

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
            Text("翻译语言（悬浮窗 ⚙ 里也可改）", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                val options = listOf("en" to "英→中", "ja" to "日→中", "zh" to "中文字幕")
                for ((code, label) in options) {
                    TextButton(onClick = {
                        lang = code
                        prefs.edit().putString("lang", code).apply()
                    }) {
                        Text(
                            text = label,
                            color = if (lang == code) MaterialTheme.colorScheme.primary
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
                valueRange = 12f..28f,
            )

            Text(
                text = "字幕模型管理",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text("VAD (silero_vad.onnx): " + if (report.hasVad) "✓ 已安装" else "✗ 缺失")
            Text("语音识别 (SenseVoice int8): " + if (report.hasAsr) "✓ 已安装" else "✗ 缺失")
            Text(
                text = "目录: ${report.root.absolutePath}",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                    Text("导入模型文件")
                }
                TextButton(onClick = { refresh++ }) {
                    Text("刷新")
                }
            }
            if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.bodySmall)
            }
            Text(
                text = "支持 sherpa-onnx SenseVoice 模型文件：model.int8.onnx / tokens.txt / silero_vad.onnx（按文件名落位）",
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { RootCaptureClient.hasRoot() }
                        rootStatus = if (ok) "root：已授权" else "root：未授权（KernelSU 弹窗里允许本应用后自动生效）"
                    }
                }) { Text("请求 root") }
                TextButton(onClick = {
                    try {
                        when {
                            !Shizuku.pingBinder() -> shizukuStatus = "Shizuku：未运行（先 adb/无线调试启动 Shizuku）"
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
            }
            Text(
                text = "采音按 root → Shizuku 顺序自动选通道；Shizuku(adb 权限) 模式仍在验证，可能受 audioserver 限制",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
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

/** 按文件名把选中的模型文件放进 models 对应目录。 */
private fun importModels(context: Context, uris: List<Uri>): Boolean {
    val root = File(context.getExternalFilesDir(null), "models")
    var ok = true
    for (uri in uris) {
        try {
            val name = displayName(context, uri) ?: continue
            val lower = name.lowercase()
            val dest: File? = when {
                lower.contains("silero") && lower.endsWith(".onnx") -> File(root, "vad/silero_vad.onnx")
                lower.endsWith("tokens.txt") -> File(root, "asr/sensevoice-int8/tokens.txt")
                lower.endsWith(".onnx") -> File(root, "asr/sensevoice-int8/model.int8.onnx")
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
