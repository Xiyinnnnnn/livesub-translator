package dev.davidv.translator.livesub.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.davidv.translator.livesub.model.ModelManager
import dev.davidv.translator.livesub.service.SubtitleService
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * TV / 投影专用首页：只有字幕——启停 + 必要设置（字号/透明度/语言/模型）。
 * 遥控器方向键移动焦点、OK 确认；焦点中有明显的金色高亮（见 TvBtn）。
 */
class TvMainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) { TvHome() }
        }
    }
}

private val FOCUS_BG = Color(0xFFFFC107)
private val DIM_TEXT = Color(0xFF9A9A9A)

/** TV 统一按钮：默认深色，焦点中金色底+黑字+白边框；支持禁用与自定义前景色。 */
@Composable
private fun TvBtn(
    text: String,
    modifier: Modifier = Modifier,
    bg: Color = Color(0xFF2B2930),
    fg: Color = Color(0xFFE6E1E5),
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val hot = focused && enabled
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .then(if (hot) Modifier.border(4.dp, Color.White, RoundedCornerShape(14.dp)) else Modifier),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (hot) FOCUS_BG else bg,
            contentColor = if (hot) Color(0xFF101010) else fg,
            disabledContainerColor = Color(0xFF2A2730),
            disabledContentColor = Color(0xFF6E6A7A),
        ),
    ) { Text(text, fontSize = 26.sp, fontWeight = if (hot) FontWeight.Bold else FontWeight.Normal) }
}

@Composable
private fun TvHome() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("livesub_ui", Context.MODE_PRIVATE) }
    val manager = remember { ModelManager(context) }
    val scope = rememberCoroutineScope()

    var tick by remember { mutableStateOf(0) }
    var font by remember { mutableStateOf(prefs.getInt("font_sp", 34)) }
    var alpha by remember { mutableStateOf(prefs.getInt("bg_alpha", 88)) }
    var running by remember { mutableStateOf(SubtitleService.isRunning) }
    var overlayOk by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var dlState by remember { mutableStateOf("") }
    var dlId by remember { mutableStateOf("") }
    var dlProgress by remember { mutableStateOf(0f) }
    var showModels by remember { mutableStateOf(false) }
    var posX by remember { mutableStateOf(prefs.getInt("tv_sub_x", 50)) }
    var posY by remember { mutableStateOf(prefs.getInt("tv_sub_y", 80)) }

    val report = remember(tick) { manager.checkModels() }
    val langs = remember(tick, report.modelId) { manager.languagesOf(report.modelId) }
    var lang by remember(tick, report.modelId) { mutableStateOf(manager.langOf(report.modelId)) }

    LaunchedEffect(Unit) {
        while (true) {
            running = SubtitleService.isRunning
            overlayOk = Settings.canDrawOverlays(context)
            delay(1500)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121212))
            .padding(horizontal = 56.dp, vertical = 30.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("livesub 实时字幕", fontSize = 44.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD0BCFF))
            Spacer(Modifier.width(28.dp))
            Text(
                text = when {
                    running -> "● 运行中"
                    !report.isComplete -> "要先下载模型"
                    else -> "○ 未运行"
                },
                fontSize = 28.sp,
                color = if (running) Color(0xFF8BC34A) else DIM_TEXT,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            if (running) {
                TvBtn("停止字幕", Modifier.height(84.dp).width(320.dp), bg = Color(0xFF5A2A2A)) {
                    context.startService(
                        Intent(context, SubtitleService::class.java)
                            .apply { action = SubtitleService.ACTION_STOP }
                    )
                    running = false
                }
            } else if (!overlayOk) {
                TvBtn("授予悬浮窗权限", Modifier.height(84.dp).width(340.dp), bg = Color(0xFF4A3B12)) {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + context.packageName)
                        )
                    )
                }
            } else {
                TvBtn("开始字幕", Modifier.height(84.dp).width(320.dp), bg = Color(0xFF3E5C36)) {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, SubtitleService::class.java)
                            .apply { action = SubtitleService.ACTION_START }
                    )
                    running = true
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("字号 $font", fontSize = 24.sp, color = Color.White)
            TvBtn("－", Modifier.height(62.dp).width(88.dp)) {
                font = (font - 2).coerceIn(12, 44)
                prefs.edit().putInt("font_sp", font).apply()
            }
            TvBtn("＋", Modifier.height(62.dp).width(88.dp)) {
                font = (font + 2).coerceIn(12, 44)
                prefs.edit().putInt("font_sp", font).apply()
            }
            Spacer(Modifier.width(28.dp))
            Text("背景透明度 $alpha%", fontSize = 24.sp, color = Color.White)
            TvBtn("－", Modifier.height(62.dp).width(88.dp)) {
                alpha = (alpha - 10).coerceIn(0, 100)
                prefs.edit().putInt("bg_alpha", alpha).apply()
            }
            TvBtn("＋", Modifier.height(62.dp).width(88.dp)) {
                alpha = (alpha + 10).coerceIn(0, 100)
                prefs.edit().putInt("bg_alpha", alpha).apply()
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("字幕位置", fontSize = 24.sp, color = Color.White)
            TvBtn("▲", Modifier.height(62.dp).width(88.dp)) {
                posY = (posY - 2).coerceIn(20, 96)
                prefs.edit().putInt("tv_sub_y", posY).apply()
            }
            TvBtn("▼", Modifier.height(62.dp).width(88.dp)) {
                posY = (posY + 2).coerceIn(20, 96)
                prefs.edit().putInt("tv_sub_y", posY).apply()
            }
            TvBtn("◀", Modifier.height(62.dp).width(88.dp)) {
                posX = (posX - 2).coerceIn(10, 90)
                prefs.edit().putInt("tv_sub_x", posX).apply()
            }
            TvBtn("▶", Modifier.height(62.dp).width(88.dp)) {
                posX = (posX + 2).coerceIn(10, 90)
                prefs.edit().putInt("tv_sub_x", posX).apply()
            }
            Spacer(Modifier.width(12.dp))
            Text("X $posX  Y $posY", fontSize = 22.sp, color = Color.White)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("翻译语言", fontSize = 24.sp, color = Color.White)
            for (code in langs) {
                TvBtn(
                    text = ModelManager.langLabel(code),
                    modifier = Modifier.height(62.dp),
                    bg = if (lang == code) Color(0xFF4F378B) else Color(0xFF2B2930),
                ) {
                    lang = code
                    manager.setLang(report.modelId, code)
                    if (SubtitleService.isRunning) {
                        // 语言是管线启动时定的，改了要重启字幕才生效
                        context.startService(
                            Intent(context, SubtitleService::class.java)
                                .apply { action = SubtitleService.ACTION_STOP }
                        )
                        ContextCompat.startForegroundService(
                            context,
                            Intent(context, SubtitleService::class.java)
                                .apply { action = SubtitleService.ACTION_START }
                        )
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            TvBtn("模型：${report.modelId}", Modifier.height(62.dp), fg = Color.White) { showModels = true }
            if (!report.isComplete) Text("缺模型", fontSize = 22.sp, color = Color(0xFFEF5350))
        }
    }

    if (showModels) {
        TvModelDialog(manager, onDismiss = { showModels = false; tick++ })
    }
}

private val DLG_BG = Color(0xFFEDEAF7)
private val DLG_TEXT = Color(0xFF1B1B1F)
private val DLG_SUB = Color(0xFF5A5470)
private val DLG_BTN = Color(0xFF4A3C7A)
private val DLG_BTN_FG = Color(0xFFFFFFFF)
private val DLG_DEL = Color(0xFF9A2E2E)

/**
 * 模型管理页（重建）：
 *  - 改用手写 Dialog：AlertDialog 有 560dp 最大宽，模型行放不下 → 按钮被裁掉（之前"没有下载/删除按钮"）
 *  - 亮底 + 深色字，和深色主页拉开对比，字不糊在一起
 *  - 每行：名称/大小 + 状态 + 「设为当前」「下载/重新下载」「删除」
 */
@Composable
private fun TvModelDialog(manager: ModelManager, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    var dlState by remember { mutableStateOf("") }
    var dlId by remember { mutableStateOf("") }
    var dlProgress by remember { mutableStateOf(0f) }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(300); runCatching { firstFocus.requestFocus() } }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier
                .width(1120.dp)
                .border(3.dp, Color(0xFF7C6FB0), RoundedCornerShape(26.dp))
                .background(DLG_BG, RoundedCornerShape(26.dp))
                .padding(horizontal = 40.dp, vertical = 32.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("字幕模型管理", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color(0xFF2A2140))
                    Spacer(Modifier.width(24.dp))
                    Text(dlState.ifBlank { "方向键选模型，OK 执行" }, fontSize = 22.sp, color = DLG_SUB, modifier = Modifier.weight(1f))
                    TvBtn("关闭", Modifier.height(60.dp).width(140.dp), bg = DLG_BTN, fg = DLG_BTN_FG, onClick = onDismiss)
                }
                Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0xFF7C6FB0)))
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    var first = true
                    val vadFile = manager.vadFile
                    val vadOk = vadFile.isFile
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Silero VAD · 2.33 MB（必装）", fontSize = 24.sp, color = DLG_TEXT, modifier = Modifier.width(620.dp))
                            Text(if (vadOk) "✓ 已安装" else "○ 未安装", fontSize = 22.sp,
                                color = if (vadOk) DLG_SUB else Color(0xFFB23C17))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            val fm = if (first) Modifier.focusRequester(firstFocus) else Modifier
                            first = false
                            TvBtn(if (vadOk) "重新下载" else "下载", Modifier.height(60.dp).width(180.dp).then(fm),
                                bg = DLG_BTN, fg = DLG_BTN_FG) {
                                scope.launch {
                                    dlId = "vad"; dlProgress = 0f; dlState = "下载中… Silero VAD"
                                    val ok = downloadVad(manager) { msg, f -> dlState = msg; dlProgress = f }
                                    dlId = ""
                                    dlState = if (ok) "Silero VAD 下载完成" else "Silero VAD 下载失败"
                                    tick++
                                }
                            }
                            TvBtn("删除", Modifier.height(60.dp).width(160.dp), bg = DLG_DEL, fg = DLG_BTN_FG, enabled = vadOk) {
                                vadFile.delete()
                                dlState = "Silero VAD 已删除"
                                tick++
                            }
                        }
                        if (dlId == "vad") LinearProgressIndicator(progress = { dlProgress }, modifier = Modifier.width(620.dp))
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFC9BEE6)))
                    for (c in ModelManager.CANDIDATES) {
                        val dir = manager.dirOf(c.id)
                        val installed = c.files.all { File(dir, it.name).isFile }
                        val current = manager.selectedId == c.id
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${c.title} · ${c.subtitle}", fontSize = 24.sp, color = DLG_TEXT, modifier = Modifier.width(620.dp))
                                Text(
                                    text = when {
                                        installed && current -> "● 当前使用"
                                        installed -> "✓ 已安装"
                                        else -> "○ 未安装"
                                    },
                                    fontSize = 22.sp,
                                    color = when {
                                        installed && current -> Color(0xFF2E7D32)
                                        installed -> DLG_SUB
                                        else -> Color(0xFFB23C17)
                                    },
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                val fm = if (first) Modifier.focusRequester(firstFocus) else Modifier
                                first = false
                                TvBtn("设为当前", Modifier.height(60.dp).width(180.dp).then(fm),
                                    bg = Color(0xFF3D7A2E), fg = DLG_BTN_FG, enabled = installed && !current) {
                                    manager.selectedId = c.id
                                    tick++
                                }
                                TvBtn(if (installed) "重新下载" else "下载", Modifier.height(60.dp).width(180.dp),
                                    bg = DLG_BTN, fg = DLG_BTN_FG) {
                                    scope.launch {
                                        dlId = c.id; dlProgress = 0f; dlState = "下载中… ${c.title}"
                                        val ok = downloadCandidate(manager, c) { msg, f -> dlState = msg; dlProgress = f }
                                        dlId = ""
                                        dlState = if (ok) "${c.title} 下载完成" else "${c.title} 下载失败"
                                        tick++
                                    }
                                }
                                TvBtn("删除", Modifier.height(60.dp).width(160.dp), bg = DLG_DEL, fg = DLG_BTN_FG,
                                    enabled = installed) {
                                    manager.deleteModel(c.id)
                                    dlState = "${c.title} 已删除"
                                    tick++
                                }
                            }
                            if (dlId == c.id) LinearProgressIndicator(progress = { dlProgress }, modifier = Modifier.width(620.dp))
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFC9BEE6)))
                    }
                }
            }
        }
    }
}
