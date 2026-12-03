package app.onyx.camera.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.Grid3x3
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.onyx.camera.camera.ControlKind
import app.onyx.camera.camera.ControlRanges
import app.onyx.camera.camera.Readout
import app.onyx.camera.data.AppSettings
import app.onyx.camera.data.CaptureMode
import app.onyx.camera.data.Level
import app.onyx.camera.ui.components.Badge
import app.onyx.camera.ui.components.Dial
import app.onyx.camera.ui.components.IconChip
import app.onyx.camera.ui.components.LensPills
import app.onyx.camera.ui.components.ModeRow
import app.onyx.camera.ui.components.Pill
import app.onyx.camera.ui.components.ShutterButton
import app.onyx.camera.ui.components.Thumbnail
import app.onyx.camera.ui.components.Viewfinder
import app.onyx.camera.ui.components.springClick
import app.onyx.camera.ui.theme.LocalOnyx
import app.onyx.camera.ui.theme.Motion
import kotlinx.coroutines.delay

@Composable
fun CameraScreen(
    vm: CameraViewModel,
    s: AppSettings,
    ui: UiState,
    readout: Readout,
    controlsIn: Boolean = true,
    onOpenPhoto: () -> Unit,
) {
    val c = LocalOnyx.current
    val lens = ui.lens
    val proc = lens?.let { s.processingFor(it.key) }
    val density = androidx.compose.ui.platform.LocalDensity.current

    // Controls spring into place: top bar drops in, bottom controls rise, slightly staggered.
    val topIn = remember { Animatable(0f) }
    val bottomIn = remember { Animatable(0f) }
    LaunchedEffect(controlsIn) {
        if (!controlsIn) return@LaunchedEffect
        launch { topIn.animateTo(1f, Motion.bouncy()) }
        delay(90)
        bottomIn.animateTo(1f, Motion.bouncy())
    }
    val topShift = with(density) { -48.dp.toPx() }
    val bottomShift = with(density) { 90.dp.toPx() }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg),
    ) {
        // ---- top bar ----
        Row(
            Modifier
                .graphicsLayer { translationY = (1f - topIn.value) * topShift; alpha = topIn.value.coerceIn(0f, 1f) }
                .statusBarsPadding()
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconChip(Icons.Outlined.Settings, "Settings") { vm.show(Screen.SETTINGS) }
            Spacer(Modifier.width(8.dp))
            IconChip(Icons.Outlined.Grid3x3, "Grid", active = s.grid) { vm.updateSettings { it.copy(grid = !it.grid) } }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // Badges slide to their new text instead of snapping.
                val formatBadge = if (s.format.wantsRaw && lens != null && !ui.rawActive) "NO RAW · JPEG" else s.format.badge
                AnimatedContent(formatBadge, transitionSpec = { slideInVertically(Motion.snappy()) { it } + fadeIn() togetherWith slideOutVertically(Motion.snappy()) { -it } + fadeOut() }, label = "fmt") { t ->
                    Badge(t, highlight = t != "NO RAW · JPEG", warn = t == "NO RAW · JPEG")
                }
                val pure = proc == null || proc.isPure
                AnimatedContent(pure, transitionSpec = { slideInVertically(Motion.snappy()) { it } + fadeIn() togetherWith slideOutVertically(Motion.snappy()) { -it } + fadeOut() }, label = "proc") { p ->
                    if (p) Badge("AI OFF") else Badge("PROC ON", warn = true)
                }
            }
        }

        // ---- viewfinder + floating controls ----
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Viewfinder(
                modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f),
                grid = s.grid,
                focus = ui.focus,
                captureKey = ui.captureCount,
                switchKey = lens?.key,
                zoomHint = lens?.multiplier ?: 1f,
                onTexture = vm::onTexture,
                onTap = vm::tapFocus,
                onLongPress = vm::clearFocus,
            ) {
                ReadoutChip(ui, readout, Modifier.align(Alignment.TopEnd).padding(12.dp))
            }

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer { translationY = (1f - bottomIn.value) * bottomShift; alpha = bottomIn.value.coerceIn(0f, 1f) }
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (!ui.front) {
                    LensPills(ui.backLenses.map { it.label }, ui.backIndex, vm::selectLens)
                    Spacer(Modifier.height(10.dp))
                }
                AnimatedVisibility(
                    visible = ui.sheetOpen && ui.mode == CaptureMode.PRO,
                    enter = slideInVertically(Motion.sheet) { it } + fadeIn(Motion.fade()),
                    exit = slideOutVertically(Motion.sheet) { it } + fadeOut(Motion.fade()),
                ) {
                    AdvancedSheet(vm, ui, readout)
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(c.bg.copy(alpha = 0f), c.bg, c.bg), startY = 0f, endY = 40f)),
                ) {
                    // PHOTO is point-and-shoot; the manual strip belongs to PRO.
                    AnimatedVisibility(
                        visible = ui.mode == CaptureMode.PRO,
                        enter = expandVertically(Motion.snappy()) + fadeIn(Motion.fade()),
                        exit = shrinkVertically(Motion.snappy()) + fadeOut(Motion.fade(120)),
                    ) {
                        QuickStrip(vm, ui, proc?.noise ?: Level.OFF, proc?.sharpen ?: Level.OFF)
                    }
                    ModeRow(CaptureMode.entries.map { it.label }, ui.mode.ordinal, vm::setMode)
                }
            }

            MessageToast(ui.message, vm::dismissMessage, Modifier.align(Alignment.TopCenter).padding(top = 56.dp))
        }

        // ---- shutter row ----
        Row(
            Modifier
                .graphicsLayer { translationY = (1f - bottomIn.value) * bottomShift; alpha = bottomIn.value.coerceIn(0f, 1f) }
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 36.dp, end = 36.dp, top = 6.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Thumbnail(ui.thumb, onOpenPhoto)
            ShutterButton(busy = ui.busy, accentRing = ui.mode == CaptureMode.PRO, onClick = vm::shutter)
            val spin by animateFloatAsState(if (ui.front) 180f else 0f, Motion.bouncy(), label = "flip")
            Box(
                Modifier
                    .size(54.dp)
                    .springClick("Switch camera", onClick = vm::flip)
                    .clip(CircleShape)
                    .background(c.surface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Cameraswitch, null, tint = c.text,
                    modifier = Modifier.size(24.dp).graphicsLayer { rotationY = spin },
                )
            }
        }
    }
}

@Composable
private fun ReadoutChip(ui: UiState, r: Readout, modifier: Modifier) {
    val pro = ui.mode == CaptureMode.PRO
    val iso = (if (pro) ui.controls.iso else null) ?: r.iso
    val exp = (if (pro) ui.controls.exposureNs else null) ?: r.exposureNs
    val wb = if (pro) ui.controls.kelvin?.let { "${it}K" } ?: "AWB" else "AWB"
    val focus = when {
        pro && ui.controls.focusDiopters != null -> "MF"
        ui.focus != null -> "AF-S"
        else -> "AF-C"
    }
    val text = listOfNotNull(
        iso?.let { "ISO $it" },
        exp?.let { ControlRanges.formatShutter(it) },
        wb,
        focus,
    ).joinToString(" · ")
    Text(
        text,
        color = Color(0xFFDDE5E8),
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x80000000))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun QuickStrip(vm: CameraViewModel, ui: UiState, noise: Level, sharpen: Level) {
    val ev = ui.ranges?.let { r -> ControlRanges.formatEv(r.evSteps(ui.controls) * r.evStep) } ?: "0.0"
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // On narrow phones these scroll sideways instead of squeezing Advanced.
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Pill("NR ${noise.label}", filled = false, onClick = vm::cycleNoise)
            Pill("Sharp ${sharpen.label}", onClick = vm::cycleSharpen)
            Pill("EV $ev") { vm.openControl(ControlKind.EV) }
        }
        Pill(if (ui.sheetOpen) "Close" else "Advanced", filled = !ui.sheetOpen, icon = Icons.Outlined.Tune, onClick = vm::toggleSheet)
    }
}

@Composable
private fun AdvancedSheet(vm: CameraViewModel, ui: UiState, readout: Readout) {
    val c = LocalOnyx.current
    val r = ui.ranges
    Column(
        Modifier
            .padding(horizontal = 10.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(c.glass)
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ControlKind.entries.forEach { k ->
                val auto = ui.controls.isAuto(k)
                val value = when {
                    r == null -> "–"
                    !auto -> r.label(k, r.indexOf(k, ui.controls, readout))
                    k == ControlKind.ISO -> readout.iso?.toString() ?: "A"
                    k == ControlKind.SHUTTER -> readout.exposureNs?.let { ControlRanges.formatShutter(it) } ?: "A"
                    k == ControlKind.WB -> "AWB"
                    k == ControlKind.FOCUS -> if (ui.focus != null) "AF-S" else "AF"
                    else -> "0.0"
                }
                ControlTile(k.label, value, auto, selected = ui.active == k && ui.sheetOpen, modifier = Modifier.weight(1f)) {
                    vm.openControl(k)
                }
            }
        }
        if (r != null) {
            val k = ui.active
            val disabled = (!r.manualSensor && (k == ControlKind.ISO || k == ControlKind.SHUTTER)) ||
                (!r.manualFocus && k == ControlKind.FOCUS)
            if (disabled) {
                Text(
                    "This lens doesn't allow manual ${k.label.lowercase()}.",
                    color = c.textFaint, fontSize = 13.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp),
                )
            } else {
                Box {
                    key(k, r) {
                        Dial(
                            count = r.count(k),
                            index = r.indexOf(k, ui.controls, readout),
                            label = { r.label(k, it) },
                            onIndex = { vm.setControl(k, it) },
                        )
                    }
                    Row(Modifier.align(Alignment.TopEnd), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallAction(if (ui.controls.isAuto(k)) "AUTO" else "Set auto", on = ui.controls.isAuto(k)) { vm.resetControl(k) }
                    }
                    Row(Modifier.align(Alignment.TopStart)) {
                        SmallAction("Reset all", on = false) { vm.resetAll() }
                    }
                }
            }
        }
    }
}

@Composable
private fun ControlTile(label: String, value: String, auto: Boolean, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalOnyx.current
    val bg by animateColorAsState(if (selected) c.accentSoft else c.surface2.copy(alpha = 0.7f), Motion.snappy(), label = "tileBg")
    val border by animateColorAsState(if (selected) c.accent else Color.Transparent, Motion.snappy(), label = "tileBorder")
    Column(
        modifier
            .height(56.dp)
            .springClick(onClick = onClick)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.5.dp, border, RoundedCornerShape(14.dp)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(label, color = if (selected) c.accent else c.textFaint, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
        Text(
            value,
            color = if (auto) c.textDim else c.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun SmallAction(text: String, on: Boolean, onClick: () -> Unit) {
    val c = LocalOnyx.current
    Text(
        text,
        color = if (on) c.accent else c.textDim,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .springClick(onClick = onClick)
            .clip(RoundedCornerShape(999.dp))
            .background(if (on) c.accentSoft else c.surface2)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun MessageToast(message: String?, onDismiss: () -> Unit, modifier: Modifier) {
    val c = LocalOnyx.current
    LaunchedEffect(message) {
        if (message != null) { delay(3500); onDismiss() }
    }
    AnimatedVisibility(
        visible = message != null,
        enter = slideInVertically(Motion.sheet) { -it } + fadeIn(),
        exit = slideOutVertically(Motion.sheet) { -it } + fadeOut(),
        modifier = modifier,
    ) {
        Text(
            message ?: "",
            color = c.text,
            fontSize = 13.sp,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .springClick(onClick = onDismiss)
                .clip(RoundedCornerShape(14.dp))
                .background(c.surface)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}
