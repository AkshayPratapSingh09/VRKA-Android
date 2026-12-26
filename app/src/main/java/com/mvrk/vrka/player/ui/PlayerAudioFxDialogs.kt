package com.mvrk.vrka.player.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mvrk.vrka.R
import com.mvrk.vrka.VrkaMonoFamily
import com.mvrk.vrka.VrkaSwitch
import com.mvrk.vrka.VrkaTokens
import com.mvrk.vrka.player.Player
import com.mvrk.vrka.player.formatProgressClock
import com.mvrk.vrka.vrkaClickable
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Adapted from YMusicV4 (https://github.com/ymusic-io/YMusicV4), licensed under GNU GPLv3.
 */

private val RATE_CHIPS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
private const val RATE_STEP = 0.05f
private const val EQ_MAX_DB = 12f
private const val BASS_MAX_DB = 12f
private const val VIRTUALIZER_MIN = 0.5f
private const val VIRTUALIZER_MAX = 2f
private val EQ_HZ = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

internal data class EqPreset(val nameRes: Int, val bands: List<Float>)

private val EQ_PRESETS = listOf(
    EqPreset(R.string.sound_preset_flat, List(10) { 0f }),
    EqPreset(R.string.sound_preset_bass, listOf(6f, 5f, 3f, 1f, 0f, 0f, 0f, 0f, 0f, 0f)),
    EqPreset(R.string.sound_preset_treble, listOf(0f, 0f, 0f, 0f, 0f, 0f, 1f, 3f, 5f, 6f)),
    EqPreset(R.string.sound_preset_voice, listOf(-4f, -3f, -1f, 1f, 3f, 4f, 3f, 1f, 0f, -1f)),
    EqPreset(R.string.sound_preset_jazz, listOf(4f, 3f, 1f, 2f, -2f, -2f, 0f, 1f, 3f, 4f)),
    EqPreset(R.string.sound_preset_rock, listOf(5f, 4f, 3f, 1f, -1f, -1f, 1f, 3f, 4f, 5f)),
    EqPreset(R.string.sound_preset_pop, listOf(-1f, 2f, 4f, 4f, 1f, -1f, -2f, -2f, 1f, 2f)),
    EqPreset(R.string.sound_preset_classical, listOf(5f, 4f, 3f, 2f, -1f, -1f, 0f, 2f, 3f, 4f)),
    EqPreset(R.string.sound_preset_electronic, listOf(4f, 3f, 1f, 0f, -2f, 2f, 1f, 2f, 3f, 4f)),
)

internal fun eqPresetNameRes(bands: List<Float>): Int {
    val norm = List(EQ_HZ.size) { bands.getOrElse(it) { 0f } }
    return EQ_PRESETS.firstOrNull { preset ->
        preset.bands.indices.all { i -> abs(norm[i] - preset.bands[i]) < 0.2f }
    }?.nameRes ?: R.string.sound_preset_custom
}

internal fun trimFloat(v: Float): String {
    val x = round(v * 100f) / 100f
    val asInt = x.toInt()
    return if (abs(x - asInt) < 0.001f) asInt.toString() else x.toString()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackFxDialog(
    player: Player,
    onDismiss: () -> Unit,
) {
    val config by player.config.collectAsStateWithLifecycle()
    val scroll = rememberScrollState()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VrkaTokens.SurfaceElevated,
        title = {
            Text(
                text = stringResource(R.string.menu_speed_pitch),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = VrkaTokens.TextPrimary,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.sound_volume_pct, (config.volume * 100).roundToInt()),
                        style = MaterialTheme.typography.labelLarge,
                        color = VrkaTokens.TextPrimary,
                    )
                    SlimSeekBar(
                        fraction = config.volume,
                        enabled = true,
                        onSeek = { player.volume = it },
                        onScrub = { f -> if (f != null) player.volume = f },
                        trackColor = VrkaTokens.BorderSubtle,
                        fillColor = VrkaTokens.AccentLight,
                        thumbColor = VrkaTokens.AccentLight,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                RateBlock(
                    title = stringResource(R.string.sound_speed),
                    value = config.speed,
                    range = 0.25f..3f,
                    onChange = { player.speed = it },
                )

                RateBlock(
                    title = stringResource(R.string.sound_pitch),
                    value = config.pitchFactor,
                    range = 0.5f..2f,
                    onChange = { player.setPitch(it) },
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    player.volume = 1f
                    player.speed = 1f
                    player.setPitch(1f)
                },
            ) {
                Text(stringResource(R.string.sound_reset), color = VrkaTokens.TextSecondary)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.sound_ok), color = VrkaTokens.AccentLight, fontWeight = FontWeight.Bold)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RateBlock(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    var scrubbing by remember { mutableStateOf<Float?>(null) }
    fun snap(raw: Float) = (round((range.start + raw * (range.endInclusive - range.start)) * 100f) / 100f)
        .coerceIn(range.start, range.endInclusive)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "$title  ${trimFloat(scrubbing ?: value)}x",
            style = MaterialTheme.typography.labelLarge,
            fontFamily = VrkaMonoFamily,
            color = VrkaTokens.TextPrimary,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RATE_CHIPS.forEach { chip ->
                val selected = abs(value - chip) < 0.01f
                val shape = RoundedCornerShape(999.dp)
                Surface(
                    shape = shape,
                    color = if (selected) VrkaTokens.AccentContainer else VrkaTokens.SurfaceInset,
                    border = BorderStroke(
                        0.75.dp,
                        if (selected) VrkaTokens.AccentLight else VrkaTokens.BorderSubtle,
                    ),
                    modifier = Modifier
                        .clip(shape)
                        .vrkaClickable(shape = shape) { onChange(chip) },
                ) {
                    Text(
                        text = "${trimFloat(chip)}x",
                        fontSize = 11.sp,
                        fontFamily = VrkaMonoFamily,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StepperButton("-") { onChange((round((value - RATE_STEP) * 100f) / 100f).coerceIn(range.start, range.endInclusive)) }
            SlimSeekBar(
                fraction = (value - range.start) / (range.endInclusive - range.start),
                enabled = true,
                onSeek = { onChange(snap(it)) },
                onScrub = { f -> scrubbing = f?.let(::snap) },
                trackColor = VrkaTokens.BorderSubtle,
                fillColor = VrkaTokens.AccentLight,
                thumbColor = VrkaTokens.AccentLight,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
            )
            StepperButton("+") { onChange((round((value + RATE_STEP) * 100f) / 100f).coerceIn(range.start, range.endInclusive)) }
        }
    }
}

@Composable
private fun StepperButton(symbol: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val callback by rememberUpdatedState(onClick)
    LaunchedEffect(pressed) {
        if (!pressed) return@LaunchedEffect
        delay(350L)
        while (true) {
            callback()
            delay(65L)
        }
    }
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(VrkaTokens.SurfaceInset)
            .border(0.75.dp, VrkaTokens.BorderSubtle, CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = callback,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = symbol,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = VrkaTokens.AccentLight,
        )
    }
}

@Composable
internal fun EqualizerFxDialog(
    player: Player,
    onDismiss: () -> Unit,
) {
    val config by player.config.collectAsStateWithLifecycle()
    val enabled = config.inAppAudioFx
    val bands = List(EQ_HZ.size) { config.eqBands.getOrElse(it) { 0f } }
    val scroll = rememberScrollState()
    var presetMenuExpanded by remember { mutableStateOf(false) }
    val presetNameRes = eqPresetNameRes(bands)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VrkaTokens.SurfaceElevated,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.sound_eq),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = VrkaTokens.TextPrimary,
                )
                if (enabled) {
                    Box {
                        val chipShape = RoundedCornerShape(8.dp)
                        Row(
                            modifier = Modifier
                                .clip(chipShape)
                                .background(VrkaTokens.SurfaceInset)
                                .border(0.75.dp, VrkaTokens.BorderSubtle, chipShape)
                                .vrkaClickable(shape = chipShape) { presetMenuExpanded = true }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(presetNameRes),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = VrkaTokens.AccentLight,
                            )
                            Icon(
                                painter = painterResource(R.drawable.ic_chevron_down),
                                contentDescription = null,
                                tint = VrkaTokens.TextSecondary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = presetMenuExpanded,
                            onDismissRequest = { presetMenuExpanded = false },
                            containerColor = VrkaTokens.SurfaceElevated,
                        ) {
                            EQ_PRESETS.forEach { preset ->
                                val selected = preset.nameRes == presetNameRes
                                DropdownMenuItem(
                                    leadingIcon = {
                                        MiniPresetCurve(
                                            preset.bands,
                                            if (selected) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = stringResource(preset.nameRes),
                                            color = if (selected) VrkaTokens.AccentLight else VrkaTokens.TextPrimary,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        player.setEqBands(preset.bands)
                                        presetMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = stringResource(R.string.settings_system_audio_fx),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = VrkaTokens.TextPrimary,
                        )
                        Text(
                            text = stringResource(R.string.settings_system_audio_fx_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = VrkaTokens.TextSecondary,
                        )
                    }
                    VrkaSwitch(
                        checked = !config.inAppAudioFx,
                        onCheckedChange = { useSystem -> player.setInAppAudioFx(!useSystem) },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = stringResource(R.string.sound_stable_volume),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = VrkaTokens.TextPrimary,
                        )
                        Text(
                            text = stringResource(R.string.sound_stable_volume_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = VrkaTokens.TextSecondary,
                        )
                    }
                    VrkaSwitch(
                        checked = config.stableVolume,
                        onCheckedChange = { player.setStableVolume(it) },
                    )
                }

                val controlsModifier = if (enabled) Modifier else Modifier.alpha(0.38f)

                FaderBank(
                    preamp = config.preampDb,
                    bands = bands,
                    enabled = enabled,
                    onPreampChange = { player.setPreamp(it) },
                    onBandChange = { idx, db -> player.setEqBand(idx, db) },
                    modifier = controlsModifier,
                )

                Row(
                    modifier = controlsModifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    RotaryKnob(
                        enabled = enabled,
                        title = stringResource(R.string.sound_bass),
                        fraction = (config.bassBoostDb + BASS_MAX_DB) / (2f * BASS_MAX_DB),
                        valueText = "${dbLabel(config.bassBoostDb)} dB",
                        onChange = { f -> player.setBassBoost((f * 2f * BASS_MAX_DB - BASS_MAX_DB).roundToInt().toFloat()) },
                    )
                    RotaryKnob(
                        enabled = enabled,
                        title = stringResource(R.string.sound_virtualizer_title),
                        fraction = virtualizerFraction(config.virtualizer),
                        valueText = "${trimFloat(config.virtualizer)}x",
                        onChange = { f -> player.setVirtualizer(virtualizerWidth(f)) },
                    )
                }
            }
        },
        dismissButton = {
            if (enabled) {
                TextButton(
                    onClick = {
                        player.setEqBands(List(10) { 0f })
                        player.setBassBoost(0f)
                        player.setVirtualizer(1f)
                        player.setPreamp(0f)
                    },
                ) {
                    Text(stringResource(R.string.sound_reset), color = VrkaTokens.TextSecondary)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.sound_ok), color = VrkaTokens.AccentLight, fontWeight = FontWeight.Bold)
            }
        },
    )
}

@Composable
private fun MiniPresetCurve(bands: List<Float>, color: Color) {
    Canvas(Modifier.size(24.dp, 12.dp)) {
        val points = bands.indices.map { i ->
            Offset(
                size.width * i / (bands.size - 1),
                size.height / 2f - bands[i] / EQ_MAX_DB * size.height / 2f,
            )
        }
        val path = Path().apply {
            moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
        }
        drawPath(path, color, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun FaderBank(
    preamp: Float,
    bands: List<Float>,
    enabled: Boolean,
    onPreampChange: (Float) -> Unit,
    onBandChange: (Int, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = VrkaTokens.AccentLight
    val master = VrkaTokens.TextPrimary
    val track = VrkaTokens.SurfaceCard
    val rule = VrkaTokens.BorderSubtle
    val capLight = VrkaTokens.TextPrimary
    val capDark = VrkaTokens.TextSecondary
    val isEnabled by rememberUpdatedState(enabled)
    val changeBand by rememberUpdatedState(onBandChange)
    val changePreamp by rememberUpdatedState(onPreampChange)

    var activeCol by remember { mutableStateOf<Int?>(null) }
    val density = LocalDensity.current
    val inset = with(density) { 10.dp.toPx() }
    val masterWidth = with(density) { 30.dp.toPx() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(VrkaTokens.SurfaceInset)
            .border(0.75.dp, rule, RoundedCornerShape(12.dp))
            .padding(horizontal = 4.dp, vertical = 10.dp),
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth()) {
                Text(
                    dbLabel(preamp),
                    style = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Bold, color = master),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(30.dp),
                )
                bands.forEachIndexed { idx, db ->
                    Text(
                        dbLabel(db),
                        style = TextStyle(
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (db == 0f && idx != activeCol) VrkaTokens.TextSecondary else accent,
                        ),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .padding(vertical = 6.dp),
            ) {
                val h = constraints.maxHeight.toFloat()
                fun yOf(db: Float) = inset + (EQ_MAX_DB - db) / (2 * EQ_MAX_DB) * (h - 2 * inset)
                fun dbAt(y: Float) = ((1f - (y - inset) / (h - 2 * inset)) * 2 * EQ_MAX_DB - EQ_MAX_DB)
                    .coerceIn(-EQ_MAX_DB, EQ_MAX_DB).roundToInt().toFloat()

                Canvas(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(bands.size, h) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                if (!isEnabled) return@awaitEachGesture
                                val bw = (size.width - masterWidth) / bands.size
                                val idx = if (down.position.x < masterWidth) {
                                    -1
                                } else {
                                    ((down.position.x - masterWidth) / bw).toInt().coerceIn(0, bands.lastIndex)
                                }
                                fun apply(y: Float) = if (idx == -1) changePreamp(dbAt(y)) else changeBand(idx, dbAt(y))
                                activeCol = idx
                                down.consume()
                                apply(down.position.y)
                                drag(down.id) { move ->
                                    apply(move.position.y)
                                    move.consume()
                                }
                                activeCol = null
                            }
                        },
                ) {
                    val bw = (size.width - masterWidth) / bands.size
                    val zeroY = yOf(0f)
                    drawLine(rule, Offset(masterWidth, zeroY), Offset(size.width, zeroY), strokeWidth = 1.dp.toPx())
                    drawLine(rule, Offset(masterWidth, 0f), Offset(masterWidth, size.height), strokeWidth = 1.dp.toPx())
                    drawFader(
                        x = masterWidth / 2f,
                        db = preamp,
                        yOf = ::yOf,
                        track = track,
                        fill = master.copy(alpha = 0.6f),
                        trackWidth = 4.dp.toPx(),
                        capSize = Size(18.dp.toPx(), 11.dp.toPx()),
                        capColor = capDark,
                        mark = accent,
                    )
                    bands.forEachIndexed { i, db ->
                        drawFader(
                            x = masterWidth + bw * (i + 0.5f),
                            db = db,
                            yOf = ::yOf,
                            track = track,
                            fill = accent,
                            trackWidth = 3.dp.toPx(),
                            capSize = Size(14.dp.toPx(), 10.dp.toPx()),
                            capColor = capLight,
                            mark = if (db == 0f && i != activeCol) capDark else accent,
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                Text(
                    "PRE",
                    style = TextStyle(fontSize = 8.5.sp, fontWeight = FontWeight.Bold, color = VrkaTokens.TextSecondary),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(30.dp),
                )
                EQ_HZ.forEachIndexed { i, hz ->
                    Text(
                        hz,
                        style = TextStyle(
                            fontSize = 8.5.sp,
                            fontWeight = if (i == activeCol) FontWeight.Bold else FontWeight.Normal,
                            color = if (i == activeCol) accent else VrkaTokens.TextSecondary,
                        ),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawFader(
    x: Float,
    db: Float,
    yOf: (Float) -> Float,
    track: Color,
    fill: Color,
    trackWidth: Float,
    capSize: Size,
    capColor: Color,
    mark: Color,
) {
    val radius = CornerRadius(trackWidth / 2)
    val top = yOf(EQ_MAX_DB)
    drawRoundRect(track, Offset(x - trackWidth / 2, top), Size(trackWidth, yOf(-EQ_MAX_DB) - top), radius)
    val y = yOf(db)
    val zero = yOf(0f)
    if (db != 0f) {
        drawRoundRect(fill, Offset(x - trackWidth / 2, minOf(y, zero)), Size(trackWidth, abs(y - zero)), radius)
    }
    val capTopLeft = Offset(x - capSize.width / 2, y - capSize.height / 2)
    val corner = CornerRadius(3.dp.toPx())
    drawRoundRect(capColor, capTopLeft, capSize, corner)
    drawLine(
        mark,
        Offset(x - capSize.width / 2 + 2.dp.toPx(), y),
        Offset(x + capSize.width / 2 - 2.dp.toPx(), y),
        strokeWidth = 1.6.dp.toPx(),
    )
}

@Composable
private fun RotaryKnob(
    enabled: Boolean,
    title: String,
    fraction: Float,
    valueText: String,
    onChange: (Float) -> Unit,
) {
    val accent = VrkaTokens.AccentLight
    val track = VrkaTokens.BorderSubtle
    val faceLight = VrkaTokens.SurfaceElevated
    val faceDark = VrkaTokens.SurfaceInset
    val current by rememberUpdatedState(fraction.coerceIn(0f, 1f))
    val change by rememberUpdatedState(onChange)
    val isEnabled by rememberUpdatedState(enabled)

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (!isEnabled) return@awaitEachGesture
                        down.consume()
                        var value = current
                        val hub = Offset(size.width / 2f, size.height / 2f)
                        var lastAngle = atan2(down.position.y - hub.y, down.position.x - hub.x) * 180f / PI.toFloat()
                        drag(down.id) { move ->
                            val fromHub = move.position - hub
                            val angle = atan2(fromHub.y, fromHub.x) * 180f / PI.toFloat()
                            val step = if (fromHub.getDistance() < size.width * 0.15f) {
                                val delta = move.positionChange()
                                (delta.x - delta.y) / (size.height * 1.5f)
                            } else {
                                ((angle - lastAngle + 540f) % 360f - 180f) / 270f
                            }
                            lastAngle = angle
                            value = (value + step).coerceIn(0f, 1f)
                            change(value)
                            move.consume()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 6.dp.toPx()
                val pad = stroke / 2 + 2.dp.toPx()
                val arcTopLeft = Offset(pad, pad)
                val arcSize = Size(size.width - 2 * pad, size.height - 2 * pad)
                drawArc(track, 135f, 270f, useCenter = false, topLeft = arcTopLeft, size = arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                val sweep = 270f * current
                if (sweep > 0f) {
                    drawArc(accent, 135f, sweep, useCenter = false, topLeft = arcTopLeft, size = arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                }
                val faceRadius = size.minDimension / 2 - pad - stroke - 5.dp.toPx()
                drawCircle(Brush.radialGradient(listOf(faceLight, faceDark), center = center, radius = faceRadius), faceRadius)
                drawCircle(track, faceRadius, style = Stroke(1.dp.toPx()))
                val rad = (135f + sweep) * PI.toFloat() / 180f
                val dotDist = faceRadius - 8.dp.toPx()
                drawCircle(accent, 3.dp.toPx(), center + Offset(cos(rad) * dotDist, sin(rad) * dotDist))
            }
            Text(
                text = valueText,
                fontSize = 12.sp,
                fontFamily = VrkaMonoFamily,
                fontWeight = FontWeight.Bold,
                color = VrkaTokens.TextPrimary,
            )
        }
        Text(
            text = title,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = VrkaTokens.TextSecondary,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

private fun virtualizerFraction(width: Float): Float =
    if (width <= 1f) (width - VIRTUALIZER_MIN) / (1f - VIRTUALIZER_MIN) / 2f
    else 0.5f + (width - 1f) / (VIRTUALIZER_MAX - 1f) / 2f

private fun virtualizerWidth(fraction: Float): Float {
    val width = if (fraction <= 0.5f) VIRTUALIZER_MIN + fraction * 2f * (1f - VIRTUALIZER_MIN)
    else 1f + (fraction - 0.5f) * 2f * (VIRTUALIZER_MAX - 1f)
    return (width * 20f).roundToInt() / 20f
}

private fun dbLabel(db: Float): String {
    val value = db.roundToInt()
    return when {
        value > 0 -> "+$value"
        value < 0 -> "-${-value}"
        else -> "0"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SleepTimerDialog(
    player: Player,
    onDismiss: () -> Unit,
) {
    val sleepMs by player.sleepTimerMs.collectAsStateWithLifecycle()
    val afterCurrent by player.sleepAfterCurrent.collectAsStateWithLifecycle()
    var minutes by remember { mutableIntStateOf(30) }
    var endOfTrack by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VrkaTokens.SurfaceElevated,
        title = {
            Text(
                text = stringResource(R.string.cd_sleep_timer),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = VrkaTokens.TextPrimary,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (sleepMs != null || afterCurrent) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = VrkaTokens.AccentContainer,
                        border = BorderStroke(0.75.dp, VrkaTokens.Accent.copy(alpha = 0.45f)),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(
                                text = if (sleepMs != null) {
                                    stringResource(R.string.sleep_pausing_in, formatProgressClock(sleepMs!!))
                                } else {
                                    stringResource(R.string.sleep_pausing_after_track)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = VrkaTokens.AccentLight,
                            )
                            if (sleepMs != null) {
                                val stopsAt = remember(nowMs, sleepMs) {
                                    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(nowMs + sleepMs!!))
                                }
                                Text(
                                    text = stringResource(R.string.sleep_stops_at, stopsAt),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = VrkaTokens.TextSecondary,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                if (sleepMs != null) {
                                    TextButton(
                                        onClick = {
                                            val extended = ((sleepMs!! + 59_999L) / 60_000L).toInt() + 5
                                            player.setSleepTimer(extended * 60_000L)
                                            onDismiss()
                                        },
                                    ) {
                                        Text(stringResource(R.string.sleep_add_5_min), color = VrkaTokens.AccentLight)
                                    }
                                }
                                TextButton(
                                    onClick = {
                                        player.setSleepTimer(null)
                                        onDismiss()
                                    },
                                ) {
                                    Text(stringResource(R.string.sleep_turn_off), color = VrkaTokens.Destructive)
                                }
                            }
                        }
                    }
                }

                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (endOfTrack) stringResource(R.string.sleep_end_of_track)
                        else stringResource(R.string.sleep_minutes_label, minutes),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = VrkaTokens.TextPrimary,
                    )
                    val previewClock = remember(nowMs, minutes) {
                        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(nowMs + minutes * 60_000L))
                    }
                    Text(
                        text = if (endOfTrack) stringResource(R.string.sleep_pausing_after_track)
                        else stringResource(R.string.sleep_stops_at, previewClock),
                        style = MaterialTheme.typography.bodySmall,
                        color = VrkaTokens.TextSecondary,
                    )
                }

                SlimSeekBar(
                    fraction = (minutes - 5).toFloat() / 175f,
                    enabled = true,
                    onSeek = { f ->
                        minutes = (5 + ((f * 175f) / 5f).roundToInt() * 5).coerceIn(5, 180)
                        endOfTrack = false
                    },
                    onScrub = { f ->
                        if (f != null) {
                            minutes = (5 + ((f * 175f) / 5f).roundToInt() * 5).coerceIn(5, 180)
                            endOfTrack = false
                        }
                    },
                    trackColor = VrkaTokens.BorderSubtle,
                    fillColor = if (endOfTrack) VrkaTokens.TextTertiary else VrkaTokens.AccentLight,
                    thumbColor = if (endOfTrack) VrkaTokens.TextTertiary else VrkaTokens.AccentLight,
                    modifier = Modifier.fillMaxWidth(),
                )

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(15, 30, 45, 60, 90).forEach { preset ->
                        val selected = !endOfTrack && minutes == preset
                        val shape = RoundedCornerShape(999.dp)
                        Surface(
                            shape = shape,
                            color = if (selected) VrkaTokens.AccentContainer else VrkaTokens.SurfaceInset,
                            border = BorderStroke(
                                0.75.dp,
                                if (selected) VrkaTokens.AccentLight else VrkaTokens.BorderSubtle,
                            ),
                            modifier = Modifier
                                .clip(shape)
                                .vrkaClickable(shape = shape) {
                                    minutes = preset
                                    endOfTrack = false
                                },
                        ) {
                            Text(
                                text = stringResource(R.string.sleep_minutes_label, preset),
                                fontSize = 11.5.sp,
                                color = if (selected) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    val endShape = RoundedCornerShape(999.dp)
                    Surface(
                        shape = endShape,
                        color = if (endOfTrack) VrkaTokens.AccentContainer else VrkaTokens.SurfaceInset,
                        border = BorderStroke(
                            0.75.dp,
                            if (endOfTrack) VrkaTokens.AccentLight else VrkaTokens.BorderSubtle,
                        ),
                        modifier = Modifier
                            .clip(endShape)
                            .vrkaClickable(shape = endShape) { endOfTrack = true },
                    ) {
                        Text(
                            text = stringResource(R.string.sleep_end_of_track),
                            fontSize = 11.5.sp,
                            color = if (endOfTrack) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
                            fontWeight = if (endOfTrack) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel), color = VrkaTokens.TextSecondary)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (endOfTrack) {
                        player.setSleepAfterCurrent(true)
                    } else {
                        player.setSleepTimer(minutes * 60_000L)
                    }
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.sleep_start), color = VrkaTokens.AccentLight, fontWeight = FontWeight.Bold)
            }
        },
    )
}
