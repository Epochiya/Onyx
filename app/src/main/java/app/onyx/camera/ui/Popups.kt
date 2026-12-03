package app.onyx.camera.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CameraFront
import androidx.compose.material.icons.outlined.CameraRear
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.FilterBAndW
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MovieFilter
import androidx.compose.material.icons.outlined.NightsStay
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.onyx.camera.camera.Lens
import app.onyx.camera.data.Base
import app.onyx.camera.data.ShootMode
import app.onyx.camera.ui.fx.glass
import app.onyx.camera.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** The modes that live in the carousel itself; the rest are in More. */
val CAROUSEL_IDS = listOf("photo", "pro", "video")

fun modeIcon(m: ShootMode): ImageVector = when {
    m.id == "photo" -> Icons.Outlined.PhotoCamera
    m.id == "pro" -> Icons.Outlined.Tune
    m.id == "video" -> Icons.Outlined.Videocam
    m.id == "night" -> Icons.Outlined.NightsStay
    m.id == "night_raw" -> Icons.Outlined.Bedtime
    m.id == "cine" -> Icons.Outlined.Movie
    m.id == "cine_log" -> Icons.Outlined.MovieFilter
    m.id == "street_bw" -> Icons.Outlined.FilterBAndW
    m.base == Base.NIGHT -> Icons.Outlined.NightsStay
    m.base.isVideo -> Icons.Outlined.Movie
    m.look?.mono == true -> Icons.Outlined.FilterBAndW
    else -> Icons.Outlined.Tune
}

/**
 * A small frosted panel: tap outside to close. [anchor] is where it grows from.
 * Like Samsung's quick menus: compact, blurred, icons with labels.
 */
@Composable
fun BoxScope.GlassPopup(
    visible: Boolean,
    onDismiss: () -> Unit,
    anchor: Alignment,
    origin: TransformOrigin,
    tag: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // Tap anywhere else to close.
    if (visible) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } })
    AnimatedVisibility(
        visible = visible,
        enter = scaleIn(Motion.bouncy(), initialScale = 0.8f, transformOrigin = origin) + fadeIn(Motion.fade(140)),
        exit = scaleOut(Motion.snappy(), targetScale = 0.85f, transformOrigin = origin) + fadeOut(Motion.fade(120)),
        modifier = modifier.align(anchor),
    ) {
        Box(
            Modifier
                .widthIn(max = 340.dp)
                .clip(RoundedCornerShape(26.dp))
                .glass(RoundedCornerShape(26.dp), Color(0x8C0A0A0C))
                .padding(10.dp)
                .testTag(tag),
        ) { content() }
    }
}

/** More: every mode not in the carousel, in a grid of icon tiles, plus Add. */
@Composable
fun MoreModes(
    modes: List<ShootMode>,
    current: String,
    onPick: (ShootMode) -> Unit,
    onLongPress: (ShootMode) -> Unit,
    onAdd: () -> Unit,
) {
    val tiles = modes.filter { it.id !in CAROUSEL_IDS }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        (tiles.map { it as ShootMode? } + null).chunked(3).forEachIndexed { row, group ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                group.forEachIndexed { col, m ->
                    val index = row * 3 + col
                    if (m == null) Tile("Add", Icons.Outlined.Add, selected = false, index = index, tag = "more_add", onClick = onAdd)
                    else Tile(m.name, modeIcon(m), selected = m.id == current, index = index, tag = "more_${m.id}", onClick = { onPick(m) }, onLongPress = { onLongPress(m) })
                }
            }
        }
    }
}

/** One icon tile; tiles pop in one after another. */
@Composable
private fun Tile(
    label: String, icon: ImageVector, selected: Boolean, index: Int, tag: String,
    onClick: () -> Unit, onLongPress: (() -> Unit)? = null,
) {
    val view = LocalView.current
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(28L * index); enter.animateTo(1f, Motion.bouncy()) }
    val bg by animateColorAsState(if (selected) Color.White else Color(0x1FFFFFFF), Motion.snappy(), label = "tileBg")
    val fg = if (selected) Color.Black else Color.White
    Column(
        Modifier
            .width(96.dp)
            .height(78.dp)
            .graphicsLayer { alpha = enter.value.coerceIn(0f, 1f); val s = 0.85f + 0.15f * enter.value; scaleX = s; scaleY = s }
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .pointerInput(label) {
                detectTapGestures(
                    onTap = { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); onClick() },
                    onLongPress = onLongPress?.let { f -> { _ -> view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); f() } },
                )
            }
            .semantics { contentDescription = label }
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, textAlign = TextAlign.Center)
    }
}

/** Camera picker: each camera with what it really is. */
@Composable
fun CameraPicker(lenses: List<Lens>, current: Lens?, onPick: (Lens) -> Unit) {
    val view = LocalView.current
    val back = lenses.filter { !it.front }
    val main = back.firstOrNull { kotlin.math.abs(it.multiplier - 1f) < 0.1f }
    Column(Modifier.width(260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("CAMERAS", color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, modifier = Modifier.padding(start = 8.dp, top = 2.dp, bottom = 4.dp))
        lenses.forEachIndexed { i, l ->
            val on = l.key == current?.key
            val bg by animateColorAsState(if (on) Color.White else Color.Transparent, Motion.snappy(), label = "camBg")
            val fg = if (on) Color.Black else Color.White
            val sub = buildList {
                if (!l.front && main != null) add("≈ ${(24f * l.multiplier).roundToInt()} mm")
                add(if (l.physical) "real lens" else "digital zoom")
                if (l.supportsRaw) add("RAW")
            }.joinToString(" · ")
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(bg)
                    .clickable(remember { MutableInteractionSource() }, null, role = Role.RadioButton) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onPick(l)
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("camera_$i"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(if (on) Color(0x14000000) else Color(0x1FFFFFFF)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (l.front) Icon(Icons.Outlined.CameraFront, null, tint = fg, modifier = Modifier.size(18.dp))
                    else Text(l.label + "×", color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(l.title, color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(sub, color = fg.copy(alpha = 0.65f), fontSize = 11.sp)
                }
                if (on) Icon(Icons.Outlined.Check, null, tint = fg, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** The camera button in the top bar: shows which camera is live. */
@Composable
fun CameraButton(current: Lens?, onClick: () -> Unit) {
    val view = LocalView.current
    Row(
        Modifier
            .height(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x1FFFFFFF))
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
            .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp)
            .semantics { contentDescription = "Choose camera. Now: ${current?.title ?: "none"}" }
            .testTag("camera_button"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (current?.front == true) Icons.Outlined.CameraFront else Icons.Outlined.CameraRear, null, tint = Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(current?.let { if (it.front) "Front" else it.label + "×" } ?: "Camera", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}
