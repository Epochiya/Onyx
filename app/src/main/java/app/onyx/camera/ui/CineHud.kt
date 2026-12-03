package app.onyx.camera.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.onyx.camera.data.VideoSpec
import app.onyx.camera.ui.theme.Motion
import java.util.Locale

private val Rec = Color(0xFFE5484D)
private val Chip = Color(0x99000000)

/** On-viewfinder overlay for video modes. */
@Composable
fun BoxScope.CineHud(ui: UiState, spec: VideoSpec, readout: app.onyx.camera.camera.Readout = app.onyx.camera.camera.Readout()) {
    // 2.39:1 guides: the frame's long side is the screen's height (hold the phone sideways).
    if (spec.guides239) Canvas(Modifier.fillMaxSize()) {
        val inner = size.height / 2.39f
        val band = ((size.width - inner) / 2f).coerceAtLeast(0f)
        if (band > 0f) {
            drawRect(Color.Black.copy(alpha = 0.45f), Offset.Zero, Size(band, size.height))
            drawRect(Color.Black.copy(alpha = 0.45f), Offset(size.width - band, 0f), Size(band, size.height))
            drawLine(Color.White.copy(alpha = 0.5f), Offset(band, 0f), Offset(band, size.height), 1.5f)
            drawLine(Color.White.copy(alpha = 0.5f), Offset(size.width - band, 0f), Offset(size.width - band, size.height), 1.5f)
        }
    }

    // Top left: REC + timecode + clip, or standby with the recording format.
    Column(Modifier.align(Alignment.TopStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (ui.recording) {
            Row(
                Modifier.clip(RoundedCornerShape(10.dp)).background(Chip).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val blink = rememberInfiniteTransition(label = "rec")
                val a by blink.animateFloat(1f, 0.25f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "a")
                val s by blink.animateFloat(1f, 0.8f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "s")
                Box(Modifier.size(10.dp).graphicsLayer { alpha = a; scaleX = s; scaleY = s }.clip(CircleShape).background(Rec))
                Spacer(Modifier.width(8.dp))
                Text("REC", color = Rec, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(10.dp))
                Timecode(ui.recStartMs, spec.fps)
            }
            ui.clipName?.let { Text(it, color = Color(0xFFDDE5E8), fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.background(Chip, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp)) }
        } else {
            Text(
                "STBY · ${spec.summary}", color = Color(0xFFDDE5E8), fontSize = 11.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Chip).padding(horizontal = 10.dp, vertical = 6.dp),
            )
            // Exposure on its own line under the status, so the two never overlap.
            val iso = (if (ui.manual) ui.controls.iso else null) ?: readout.iso
            val exp = (if (ui.manual) ui.controls.exposureNs else null) ?: readout.exposureNs
            val line = listOfNotNull(iso?.let { "ISO $it" }, exp?.let { app.onyx.camera.camera.ControlRanges.formatShutter(it) }, ui.controls.kelvin?.takeIf { ui.manual }?.let { "${it}K" } ?: "AWB").joinToString(" · ")
            Text(line, color = Color(0xFFDDE5E8), fontSize = 11.sp, modifier = Modifier.background(Chip, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
            if (spec.log && !ui.logActive) {
                Text("Log not supported here · recording normal", color = Color(0xFFF0B45A), fontSize = 11.sp, modifier = Modifier.background(Chip, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
            } else if (ui.logActive) {
                Text("Onyx Log · viewing as normal", color = Color(0xFF5EC8D8), fontSize = 11.sp, modifier = Modifier.background(Chip, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }

    // Right edge: audio meters.
    if (ui.recording) AudioMeters(ui.level, Modifier.align(Alignment.CenterEnd).padding(end = 10.dp))

    // Bottom: warnings drop in when they matter.
    Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 132.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AnimatedVisibility(ui.ndWarning, enter = slideInVertically(Motion.snappy()) { it } + fadeIn(), exit = slideOutVertically(Motion.snappy()) { it } + fadeOut()) {
            Warning("Too bright for 180° · add an ND filter")
        }
        AnimatedVisibility(ui.heatMinutes != null, enter = slideInVertically(Motion.snappy()) { it } + fadeIn(), exit = fadeOut()) {
            Warning("About ${ui.heatMinutes ?: 0} min before the phone gets too hot")
        }
    }
}

@Composable
private fun Warning(text: String) {
    Text(
        text, color = Color(0xFF1A1200), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Color(0xFFF0B45A)).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** HH:MM:SS:FF since recording started, at the clip's frame rate. */
@Composable
private fun Timecode(startMs: Long, fps: Int) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startMs) { while (true) withFrameMillis { now = System.currentTimeMillis() } }
    val ms = (now - startMs).coerceAtLeast(0)
    val s = ms / 1000
    val f = ((ms % 1000) * fps / 1000).toInt()
    Text(
        String.format(Locale.US, "%02d:%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60, f),
        color = Color.White, fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
    )
}

/** Two bars (the phone mic is mixed to both) that rise fast and fall slowly, with a peak tick. */
@Composable
private fun AudioMeters(level: Float, modifier: Modifier) {
    val shown by animateFloatAsState(level.coerceIn(0f, 1f), tween(80, easing = LinearEasing), label = "lvl")
    val h = 120.dp
    Row(
        modifier
            .semantics { contentDescription = "Audio level" }
            .clip(RoundedCornerShape(8.dp)).background(Chip).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        repeat(2) { ch ->
            Canvas(Modifier.width(6.dp).height(h)) {
                drawRoundRect(Color.White.copy(alpha = 0.15f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                // A touch of difference between channels so it reads as stereo.
                val v = (shown * (if (ch == 0) 1f else 0.94f)).coerceIn(0f, 1f)
                val top = size.height * (1f - v)
                drawRoundRect(
                    Brush.verticalGradient(listOf(Rec, Color(0xFFF0B45A), Color(0xFF5AC46C)), 0f, size.height),
                    topLeft = Offset(0f, top), size = Size(size.width, size.height - top),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
                )
            }
        }
    }
}
