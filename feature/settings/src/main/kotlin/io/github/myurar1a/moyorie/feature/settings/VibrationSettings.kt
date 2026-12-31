package io.github.myurar1a.moyorie.feature.settings

import android.content.Context
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.VibrationEvent
import io.github.myurar1a.moyorie.core.model.VibrationPattern
import io.github.myurar1a.moyorie.core.model.VibrationPreset
import io.github.myurar1a.moyorie.core.model.VibrationSpec
import io.github.myurar1a.moyorie.core.model.VibrationWaveform
import io.github.myurar1a.moyorie.core.ui.PresetNumericField
import io.github.myurar1a.moyorie.core.ui.SettingEnumChipRow
import io.github.myurar1a.moyorie.core.ui.SettingSwitchRow

/**
 * Test playback for the vibration settings screen, implemented inside
 * feature:settings so the screen does not depend on feature:tracking.
 * Plays the inheritance-resolved spec exactly as the tracking side
 * would (same [VibrationWaveform.timings], USAGE_NOTIFICATION so DND /
 * silent mode are honored). The VIBRATE permission is declared by the
 * tracking manifest and merged into the app.
 */
object VibrationTestPlayer {
    fun play(context: Context, spec: VibrationSpec): Boolean {
        return runCatching {
            val vibrator = ContextCompat.getSystemService(context, VibratorManager::class.java)
                ?.defaultVibrator ?: return@runCatching false
            if (!vibrator.hasVibrator()) return@runCatching false
            val effective = VibrationWaveform.effectiveSpec(spec, vibrator.hasAmplitudeControl())
            val timings = VibrationWaveform.timings(effective) ?: return@runCatching false
            val effect = if (vibrator.hasAmplitudeControl()) {
                val amplitudes = VibrationWaveform.amplitudes(
                    effective,
                    VibrationEffect.DEFAULT_AMPLITUDE,
                ) ?: return@runCatching false
                VibrationEffect.createWaveform(timings, amplitudes, -1)
            } else {
                VibrationEffect.createWaveform(timings, -1)
            }
            val attributes = VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_NOTIFICATION)
                .build()
            vibrator.vibrate(effect, attributes)
            true
        }.getOrDefault(false)
    }
}

/** Display name + one-line summary helpers for vibration specs. */
object VibrationSpecText {
    fun eventName(event: VibrationEvent): String = when (event) {
        VibrationEvent.TARGET_APPROACH -> "指定駅接近"
        VibrationEvent.RED_NEW -> "赤新（初アクセス候補）"
        VibrationEvent.YELLOW_NEW -> "黄新（今月初アクセス候補）"
        VibrationEvent.TODAY_NEW -> "今日新（今日初アクセス候補）"
        VibrationEvent.NEAREST_CHANGE -> "最寄駅変更"
        VibrationEvent.RE_NOTIFY -> "リマインダ通知"
    }

    fun patternName(pattern: VibrationPattern): String = when (pattern) {
        VibrationPattern.NONE -> "なし"
        VibrationPattern.SHORT -> "短い"
        VibrationPattern.DOUBLE -> "2連"
        VibrationPattern.LONG -> "長い"
        VibrationPattern.TRIPLE -> "3連"
        VibrationPattern.REPEAT -> "短い"
    }

    fun presetName(preset: VibrationPreset): String = when (preset) {
        VibrationPreset.RISE -> "上昇"
        VibrationPreset.FALL -> "下降"
        VibrationPreset.HEARTBEAT -> "心拍"
        VibrationPreset.WAVE -> "波"
        VibrationPreset.KNOCK -> "ノック"
        VibrationPreset.GENTLE -> "そっと"
    }

    /** Speed multiplier label, e.g. 125 -> "x1.25" (larger = faster). */
    fun speedLabel(speedPercent: Int): String {
        val text = "%.2f".format(speedPercent / 100.0).trimEnd('0').trimEnd('.')
        return "x$text"
    }

    /** e.g. "2連 ×2回・間隔300ms・速度x1.25"; NONE collapses to "なし". */
    fun summary(spec: VibrationSpec): String {
        val s = spec.sanitized()
        if (s.preset == null && s.pattern == VibrationPattern.NONE) return "なし"
        val parts = mutableListOf(
            s.preset?.let { presetName(it) } ?: patternName(s.pattern),
        )
        if (s.repeatCount > 1) {
            parts += "×${s.repeatCount}回"
            parts += "間隔${s.repeatGapMs}ms"
        }
        if (s.speedPercent() != 100) parts += "速度${speedLabel(s.speedPercent())}"
        return parts.joinToString("・")
    }
}

// Five gap choices: always rendered as chips (never the segmented
// control), so the row does not change shape with the option count.
private val GAP_CHIPS_MS = listOf(150, 300, 450, 600, 800)
private val SPEED_STEPS_PERCENT = listOf(50, 75, 100, 125, 150, 175, 200)

/**
 * Vibration detail screen content: master switch, common-spec editor,
 * and one expandable row per event (name + resolved summary + test
 * playback; expanding reveals the inherit-common toggle and the spec
 * editor). A null per-event spec in [AppSettings] means inherit.
 */
@Composable
fun VibrationSettingsContent(
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
) {
    val context = LocalContext.current
    val s = settings.normalized()
    var expandedEvent by remember { mutableStateOf<VibrationEvent?>(null) }

    SettingSwitchRow(
        title = "バイブレーション",
        description = SettingsDescriptions.VIBRATION,
        checked = s.vibrationEnabled,
    ) { on -> onUpdateSettings { it.normalized().copy(vibrationEnabled = on) } }

    Text(
        "共通設定",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
    )
    Text(
        "イベント別に設定していない項目は、この共通設定を使います。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    VibrationSpecEditor(
        spec = s.resolvedVibrationCommon(),
        enabled = s.vibrationEnabled,
        onSpecChange = { spec ->
            onUpdateSettings { it.normalized().copy(vibrationCommon = spec.sanitized()) }
        },
    )
    OutlinedButton(
        onClick = { VibrationTestPlayer.play(context, s.resolvedVibrationCommon()) },
        enabled = s.resolvedVibrationCommon().let { it.preset != null || it.pattern != VibrationPattern.NONE },
    ) { Text("共通設定をテスト再生") }

    HorizontalDivider()
    Text(
        "イベント別設定",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
    )
    Text(
        "赤新・黄新・今日新はmoyorieの記録に基づく推定です。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    VibrationEvent.entries.forEach { event ->
        val override = s.eventOverride(event)
        val resolved = s.vibrationSpecFor(event)
        val expanded = expandedEvent == event
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable { expandedEvent = if (expanded) null else event },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            VibrationSpecText.eventName(event),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (override == null) {
                                "共通を使う（${VibrationSpecText.summary(resolved)}）"
                            } else {
                                VibrationSpecText.summary(resolved)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = { VibrationTestPlayer.play(context, resolved) },
                        enabled = resolved.preset != null || resolved.pattern != VibrationPattern.NONE,
                    ) { Text("テスト再生") }
                    Icon(
                        painter = painterResource(R.drawable.ic_settings_chevron_down),
                        contentDescription = if (expanded) "閉じる" else "開く",
                        modifier = Modifier
                            .size(24.dp)
                            .rotate(if (expanded) 180f else 0f),
                    )
                }
                if (expanded) {
                    SettingSwitchRow(
                        title = "共通を使う",
                        checked = override == null,
                        enabled = s.vibrationEnabled,
                    ) { useCommon ->
                        onUpdateSettings { current ->
                            val base = current.normalized()
                            base.withEventOverride(
                                event,
                                if (useCommon) null else base.vibrationSpecFor(event),
                            )
                        }
                    }
                    if (override != null) {
                        VibrationSpecEditor(
                            spec = override,
                            enabled = s.vibrationEnabled,
                            onSpecChange = { spec ->
                                onUpdateSettings { current ->
                                    current.normalized()
                                        .withEventOverride(event, spec.sanitized())
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

/** Pattern/preset / repeat count / gap / speed editor for one spec. */
@Composable
private fun VibrationSpecEditor(
    spec: VibrationSpec,
    enabled: Boolean,
    onSpecChange: (VibrationSpec) -> Unit,
) {
    val s = spec.sanitized()
    val context = LocalContext.current
    // Existing patterns plus a "プリセット" entry; choosing it reveals
    // the amplitude-preset choices below (and test-plays the choice).
    SettingEnumChipRow(
        title = "パターン",
        options = listOf(
            "SHORT" to "短い",
            "DOUBLE" to "2連",
            "LONG" to "長い",
            "TRIPLE" to "3連",
            "NONE" to "なし",
            "PRESET" to "プリセット",
        ),
        selected = if (s.preset != null) "PRESET" else s.pattern.name,
        enabled = enabled,
    ) { choice ->
        if (choice == "PRESET") {
            val next = s.copy(preset = s.preset ?: VibrationPreset.RISE)
            onSpecChange(next)
            VibrationTestPlayer.play(context, next)
        } else {
            onSpecChange(
                s.copy(
                    preset = null,
                    pattern = VibrationPattern.valueOf(choice),
                ),
            )
        }
    }
    if (s.preset != null) {
        SettingEnumChipRow(
            title = "プリセット（振幅カーブ）",
            options = VibrationPreset.entries.map {
                it to VibrationSpecText.presetName(it)
            },
            selected = s.preset,
            enabled = enabled,
        ) { preset ->
            val next = s.copy(preset = preset)
            onSpecChange(next)
            // Test-play on selection so the curve can be felt at once.
            VibrationTestPlayer.play(context, next)
        }
    }
    if (s.preset != null || s.pattern != VibrationPattern.NONE) {
        VibrationWaveformPreview(spec = s)
        SettingEnumChipRow(
            title = "回数",
            options = (1..5).map { it to "${it}回" },
            selected = s.repeatCount,
            enabled = enabled,
        ) { count -> onSpecChange(s.copy(repeatCount = count)) }
        if (s.repeatCount > 1) {
            SettingEnumChipRow(
                title = "繰り返しの間隔",
                options = GAP_CHIPS_MS.map { it to "${it}ms" },
                selected = GAP_CHIPS_MS.minByOrNull { kotlin.math.abs(it - s.repeatGapMs) }
                    ?: 300,
                enabled = enabled,
            ) { gap -> onSpecChange(s.copy(repeatGapMs = gap)) }
        }
        PresetNumericField(
            title = "速度",
            description = "倍率が大きいほど速く（短く）なります。",
            value = s.speedPercent(),
            presets = SPEED_STEPS_PERCENT,
            format = { VibrationSpecText.speedLabel(it) },
            customRange = 50f..200f,
            toFloat = { it.toFloat() },
            fromFloat = { kotlin.math.round(it).toInt() },
            parseInput = { input ->
                input.trim().removePrefix("x").toDoubleOrNull()
                    ?.let { kotlin.math.round(it * 100).toInt() }
            },
            inputText = { (it / 100.0).toString() },
            inputLabel = "カスタム値（倍率）",
            enabled = enabled,
            snapStep = 5f,
            onValueChange = { speed ->
                onSpecChange(s.copy(speedMultiplierPercent = speed.coerceIn(50, 200)))
            },
        )
    }
}

/** Final-waveform preview: segment widths = durations, heights = amplitudes. */
@Composable
private fun VibrationWaveformPreview(spec: VibrationSpec) {
    val timings = VibrationWaveform.timings(spec) ?: return
    val amplitudes = VibrationWaveform.amplitudes(spec) ?: return
    val barColor = MaterialTheme.colorScheme.primary
    val axisColor = MaterialTheme.colorScheme.outlineVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "波形プレビュー（${VibrationWaveform.totalDurationMs(timings)}ms）",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            val total = timings.sum().toFloat().coerceAtLeast(1f)
            drawLine(
                color = axisColor,
                start = Offset(0f, size.height - 1f),
                end = Offset(size.width, size.height - 1f),
                strokeWidth = 2f,
            )
            var x = 0f
            for (i in timings.indices) {
                val w = timings[i] / total * size.width
                val amplitude = amplitudes.getOrElse(i) { 0 }
                if (amplitude > 0 && w > 0f) {
                    val h = amplitude / 255f * (size.height - 4f)
                    drawRect(
                        color = barColor,
                        topLeft = Offset(x, size.height - h),
                        size = Size(w.coerceAtLeast(2f), h),
                    )
                }
                x += w
            }
        }
    }
}

/** Per-event override spec, or null when inheriting the common spec. */
internal fun AppSettings.eventOverride(event: VibrationEvent): VibrationSpec? =
    when (event) {
        VibrationEvent.TARGET_APPROACH -> vibrationTargetApproach
        VibrationEvent.RED_NEW -> vibrationRedNew
        VibrationEvent.YELLOW_NEW -> vibrationYellowNew
        VibrationEvent.TODAY_NEW -> vibrationTodayNew
        VibrationEvent.NEAREST_CHANGE -> vibrationNearestChange
        VibrationEvent.RE_NOTIFY -> vibrationReNotify
    }

internal fun AppSettings.withEventOverride(
    event: VibrationEvent,
    spec: VibrationSpec?,
): AppSettings = when (event) {
    VibrationEvent.TARGET_APPROACH -> copy(vibrationTargetApproach = spec)
    VibrationEvent.RED_NEW -> copy(vibrationRedNew = spec)
    VibrationEvent.YELLOW_NEW -> copy(vibrationYellowNew = spec)
    VibrationEvent.TODAY_NEW -> copy(vibrationTodayNew = spec)
    VibrationEvent.NEAREST_CHANGE -> copy(vibrationNearestChange = spec)
    VibrationEvent.RE_NOTIFY -> copy(vibrationReNotify = spec)
}
