package app.onyx.camera.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.heightIn
import app.onyx.camera.ui.components.ZoomControl
import androidx.compose.runtime.CompositionLocalProvider
import app.onyx.camera.ui.fx.LivingBackground
import app.onyx.camera.ui.fx.LocalBackdrop
import app.onyx.camera.ui.fx.glass
import app.onyx.camera.ui.fx.parallax
import app.onyx.camera.ui.fx.rememberBackdrop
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
import app.onyx.camera.data.ShootMode
import app.onyx.camera.data.StripItem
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
    val frameRatio by animateFloatAsState(if (ui.mode.isVideo) 9f / 16f else 3f / 4f, Motion.gentle(), label = "frame")
    val logMonitor = remember { app.onyx.camera.editor.EditParams(curves = mapOf(app.onyx.camera.editor.CurveChannel.RGB to app.onyx.camera.camera.OnyxLog.monitorCurve())) }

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

    // Quick menus and the long-press mode menu.
    var moreOpen by remember { mutableStateOf(false) }
    var cameraOpen by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<ShootMode?>(null) }

    // The viewfinder is recorded once so floating panels can frost over it.
    val backdrop = rememberBackdrop()
    CompositionLocalProvider(LocalBackdrop provides backdrop) {
    Box(Modifier.fillMaxSize()) {
    // A slow aurora breathes under the controls.
    LivingBackground(Modifier.fillMaxSize(), strength = 0.2f)
    Column(Modifier.fillMaxSize()) {
        // ---- top bar ----
        Row(
            Modifier
                .parallax(4.dp)
                .graphicsLayer { translationY = (1f - topIn.value) * topShift; alpha = topIn.value.coerceIn(0f, 1f) }
                .statusBarsPadding()
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconChip(Icons.Outlined.Settings, "Settings") { vm.show(Screen.SETTINGS) }
            Spacer(Modifier.width(8.dp))
            IconChip(Icons.Outlined.Grid3x3, "Grid", active = s.grid) { vm.updateSettings { it.copy(grid = !it.grid) } }
            Spacer(Modifier.width(8.dp))
            CameraButton(ui.lens) { moreOpen = false; cameraOpen = !cameraOpen }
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

        // ---- viewfinder area: a fixed height; nothing in it moves when panels come and go ----
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            Viewfinder(
                // The frame reshapes to 16:9 for video.
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().aspectRatio(frameRatio, matchHeightConstraintsFirst = false),
                grid = s.grid,
                focus = ui.focus,
                captureKey = ui.captureCount,
                switchKey = lens?.key,
                zoomHint = lens?.multiplier ?: 1f,
                // Onyx Log is viewed back in normal contrast; otherwise the mode's own look.
                look = if (ui.logActive) logMonitor else ui.mode.look,
                lookCube = ui.lookCube,
                backdrop = backdrop,
                switching = ui.switching,
                onTexture = vm::onTexture,
                onTap = vm::tapFocus,
                onLongPress = vm::clearFocus,
                onPinch = vm::pinchZoom,
            ) {
                // Video shows its own status line (with the readout in it), so they never collide.
                if (ui.mode.isVideo) CineHud(ui, ui.mode.videoSpec, readout)
                else ReadoutChip(ui, readout, Modifier.align(Alignment.TopEnd).padding(12.dp))
            }

            // Fixed slots at the bottom of the area: zoom above, the mode's controls below.
            // They never shift; the Advanced sheet slides over them instead.
            val sheetUp = ui.sheetOpen && !ui.editingStrip
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer { translationY = (1f - bottomIn.value) * bottomShift; alpha = bottomIn.value.coerceIn(0f, 1f) }
                    .fillMaxWidth()
                    .testTag("bottom_slots"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val zoomAlpha by animateFloatAsState(if (ui.front || sheetUp || ui.editingStrip) 0f else 1f, Motion.snappy(), label = "zoomAlpha")
                Box(Modifier.height(64.dp).fillMaxWidth().graphicsLayer { alpha = zoomAlpha }, contentAlignment = Alignment.Center) {
                    if (!ui.front && zoomAlpha > 0.01f) {
                        ZoomControl(
                            zoom = ui.zoom, stops = ui.zoomStops, min = ui.minZoom, max = ui.maxZoom,
                            onZoom = vm::setZoom, onSelectStop = vm::selectLens,
                            modifier = Modifier.parallax(9.dp),
                        )
                    }
                }
                // Each mode brings its own controls; Photo brings none. The slot keeps its height either way.
                val noise = ui.mode.noise ?: proc?.noise ?: Level.OFF
                val sharpen = ui.mode.sharpen ?: proc?.sharpen ?: Level.OFF
                Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("strip_slot"), contentAlignment = Alignment.BottomCenter) {
                    AnimatedContent(
                        targetState = if (ui.editingStrip) 2 else if (ui.mode.strip.isNotEmpty()) 1 else 0,
                        transitionSpec = { (fadeIn(Motion.fade(200)) + slideInVertically(Motion.snappy()) { it / 3 }) togetherWith fadeOut(Motion.fade(120)) },
                        label = "strip",
                    ) { which ->
                        when (which) {
                            2 -> StripEditor(vm, ui)
                            1 -> ControlStrip(vm, ui, readout, noise, sharpen)
                            else -> Spacer(Modifier.fillMaxWidth().height(56.dp))
                        }
                    }
                }
            }

            // The Advanced sheet rises over the slots.
            androidx.compose.animation.AnimatedVisibility(
                visible = sheetUp,
                enter = slideInVertically(Motion.sheet) { it } + fadeIn(Motion.fade()),
                exit = slideOutVertically(Motion.sheet) { it } + fadeOut(Motion.fade()),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 60.dp),
            ) {
                AdvancedSheet(vm, ui, readout)
            }

            MessageToast(ui.message, vm::dismissMessage, Modifier.align(Alignment.TopCenter).padding(top = 56.dp))

            // Quick menus, frosted over the live picture.
            GlassPopup(
                visible = moreOpen, onDismiss = { moreOpen = false },
                anchor = Alignment.BottomCenter, origin = TransformOrigin(0.5f, 1f), tag = "more_popup",
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                MoreModes(
                    s.modes, ui.mode.id,
                    onPick = { moreOpen = false; vm.setMode(it) },
                    onLongPress = { moreOpen = false; menuFor = it },
                    onAdd = { moreOpen = false; vm.newMode() },
                )
            }
            GlassPopup(
                visible = cameraOpen, onDismiss = { cameraOpen = false },
                anchor = Alignment.TopStart, origin = TransformOrigin(0.2f, 0f), tag = "camera_popup",
                modifier = Modifier.padding(start = 12.dp, top = 4.dp),
            ) {
                CameraPicker(ui.lenses, ui.lens) { l ->
                    cameraOpen = false
                    if (l.front) { if (!ui.front) vm.flip() }
                    else vm.selectLens(ui.backLenses.indexOfFirst { it.key == l.key })
                }
            }
        }

        // ---- mode carousel: Photo, Pro, Video, and More (which shows the chosen extra mode's name) ----
        val modes = s.modes
        val main = CAROUSEL_IDS.mapNotNull { id -> modes.firstOrNull { it.id == id } }
        val inMore = main.none { it.id == ui.mode.id }
        Box(Modifier.fillMaxWidth().graphicsLayer { alpha = bottomIn.value.coerceIn(0f, 1f) }) {
            ModeRow(
                main.map { it.label } + (if (inMore) ui.mode.label + " ▾" else "MORE ▾"),
                if (inMore) main.size else main.indexOfFirst { it.id == ui.mode.id },
                onSelect = { i -> if (i < main.size) { moreOpen = false; vm.setMode(main[i]) } else { cameraOpen = false; moreOpen = !moreOpen } },
                onLongPress = { i -> menuFor = if (i < main.size) main[i] else ui.mode },
                swipeMax = main.size - 1,
            )
            ModeMenu(menuFor, onDismiss = { menuFor = null }, vm = vm)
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
            ShutterButton(busy = ui.busy, accentRing = ui.manual, onClick = vm::shutter, video = ui.mode.isVideo, recording = ui.recording)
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
    }
}

@Composable
private fun ReadoutChip(ui: UiState, r: Readout, modifier: Modifier) {
    val pro = ui.manual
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
            .parallax(5.dp)
            .glass(RoundedCornerShape(10.dp), Color(0x80000000))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** Text on a strip button for each control. */
private fun stripLabel(item: StripItem, ui: UiState, readout: Readout, noise: Level, sharpen: Level): String {
    val r = ui.ranges
    fun manualOr(kind: ControlKind, auto: String) =
        if (r != null && !ui.controls.isAuto(kind)) r.label(kind, r.indexOf(kind, ui.controls, readout)) else auto
    return when (item) {
        StripItem.NR -> "NR ${noise.label}"
        StripItem.SHARP -> "Sharp ${sharpen.label}"
        StripItem.EV -> "EV " + (r?.let { ControlRanges.formatEv(it.evSteps(ui.controls) * it.evStep) } ?: "0.0")
        StripItem.ISO -> "ISO " + manualOr(ControlKind.ISO, "A")
        StripItem.SHUTTER -> manualOr(ControlKind.SHUTTER, "Shutter A")
        StripItem.WB -> manualOr(ControlKind.WB, "AWB")
        StripItem.FOCUS -> manualOr(ControlKind.FOCUS, "AF")
        StripItem.ADVANCED -> if (ui.sheetOpen) "Close" else "Advanced"
        StripItem.RACK -> "Rack"
    }
}

private fun stripAction(item: StripItem, vm: CameraViewModel) {
    when (item) {
        StripItem.NR -> vm.cycleNoise()
        StripItem.SHARP -> vm.cycleSharpen()
        StripItem.EV -> vm.openControl(ControlKind.EV)
        StripItem.ISO -> vm.openControl(ControlKind.ISO)
        StripItem.SHUTTER -> vm.openControl(ControlKind.SHUTTER)
        StripItem.WB -> vm.openControl(ControlKind.WB)
        StripItem.FOCUS -> vm.openControl(ControlKind.FOCUS)
        StripItem.ADVANCED -> vm.toggleSheet()
        StripItem.RACK -> vm.pullFocus()
    }
}

/** The mode's controls. Long-press anywhere on the strip to rearrange it. */
@Composable
private fun ControlStrip(vm: CameraViewModel, ui: UiState, readout: Readout, noise: Level, sharpen: Level) {
    val view = androidx.compose.ui.platform.LocalView.current
    val items = ui.mode.strip
    Row(
        Modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                detectTapGestures(onLongPress = {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    vm.editStrip(true)
                })
            }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // On narrow phones these scroll sideways instead of squeezing Advanced.
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items.filter { it != StripItem.ADVANCED }.forEach { item ->
                if (item == StripItem.RACK) RackPills(vm, ui)
                else Pill(stripLabel(item, ui, readout, noise, sharpen)) { stripAction(item, vm) }
            }
        }
        if (StripItem.ADVANCED in items) {
            Pill(stripLabel(StripItem.ADVANCED, ui, readout, noise, sharpen), filled = !ui.sheetOpen, icon = Icons.Outlined.Tune, onClick = vm::toggleSheet)
        }
    }
}

/**
 * Layout edit: controls wiggle; drag one sideways to move it, tap × to hide it,
 * and add hidden ones back from the tray.
 */
@Composable
private fun StripEditor(vm: CameraViewModel, ui: UiState) {
    val c = LocalOnyx.current
    val view = androidx.compose.ui.platform.LocalView.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val step = with(density) { 76.dp.toPx() }
    var items by remember(ui.mode.id) { mutableStateOf(ui.mode.strip) }
    var dragging by remember { mutableStateOf<StripItem?>(null) }
    var dragX by remember { mutableFloatStateOf(0f) }
    val hidden = StripItem.entries.filter { it !in items && (ui.manual || !it.manualOnly) }
    val wiggle = androidx.compose.animation.core.rememberInfiniteTransition(label = "wiggle")
    val w by wiggle.animateFloat(
        -1f, 1f,
        androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(140), androidx.compose.animation.core.RepeatMode.Reverse),
        label = "w",
    )
    fun save(list: List<StripItem>) { items = list; vm.setStrip(list) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ON SCREEN · drag to move", color = c.textFaint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp, modifier = Modifier.weight(1f))
            if (ui.mode.builtIn) SmallAction("Reset", on = false) { vm.resetStrip(); vm.editStrip(false) }
            Spacer(Modifier.width(6.dp))
            SmallAction("Done", on = true) { vm.editStrip(false) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (items.isEmpty()) Text("Nothing on screen. Add controls below.", color = c.textFaint, fontSize = 13.sp, modifier = Modifier.padding(vertical = 10.dp))
            items.forEachIndexed { i, item ->
                val isDragged = dragging == item
                Box(
                    Modifier
                        .graphicsLayer {
                            rotationZ = if (isDragged) 0f else w * (if (i % 2 == 0) 1.6f else -1.6f)
                            translationX = if (isDragged) dragX else 0f
                            val s = if (isDragged) 1.08f else 1f
                            scaleX = s; scaleY = s
                        }
                        .zIndex(if (isDragged) 1f else 0f)
                        .pointerInput(item) {
                            detectDragGestures(
                                onDragStart = { dragging = item; dragX = 0f; view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK) },
                                onDragEnd = { dragging = null; dragX = 0f; vm.setStrip(items) },
                                onDragCancel = { dragging = null; dragX = 0f },
                            ) { change, d ->
                                change.consume()
                                dragX += d.x
                                val idx = items.indexOf(item)
                                // Snap past a neighbour once dragged far enough.
                                if (dragX > step * 0.6f && idx < items.size - 1) {
                                    items = items.toMutableList().also { java.util.Collections.swap(it, idx, idx + 1) }
                                    dragX -= step; view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                } else if (dragX < -step * 0.6f && idx > 0) {
                                    items = items.toMutableList().also { java.util.Collections.swap(it, idx, idx - 1) }
                                    dragX += step; view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                }
                            }
                        },
                ) {
                    Row(
                        Modifier.clip(RoundedCornerShape(999.dp)).background(c.surface).border(1.dp, c.accent.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(item.label, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier.size(26.dp).clip(CircleShape).background(c.surface2)
                                .springClick("Hide ${item.label}") { save(items - item) },
                            contentAlignment = Alignment.Center,
                        ) { Text("×", color = c.textDim, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
        if (hidden.isNotEmpty()) {
            Text("HIDDEN · tap to add", color = c.textFaint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                hidden.forEach { item ->
                    Text(
                        "+ ${item.label}", color = c.textDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                        modifier = Modifier
                            .springClick("Add ${item.label}") { save(items + item) }
                            .clip(RoundedCornerShape(999.dp))
                            .border(1.dp, c.line, RoundedCornerShape(999.dp))
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}

/** Long-press a mode: rearrange its controls; edit or delete it if it's yours. */
@Composable
private fun ModeMenu(mode: ShootMode?, onDismiss: () -> Unit, vm: CameraViewModel) {
    var confirmDelete by remember { mutableStateOf<ShootMode?>(null) }
    androidx.compose.material3.DropdownMenu(expanded = mode != null, onDismissRequest = onDismiss) {
        if (mode != null) {
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Rearrange controls") },
                onClick = { onDismiss(); vm.setMode(mode); vm.editStrip(true) },
            )
            if (!mode.builtIn) {
                androidx.compose.material3.DropdownMenuItem(text = { Text("Edit \"${mode.name}\"") }, onClick = { onDismiss(); vm.editMode(mode) })
                androidx.compose.material3.DropdownMenuItem(text = { Text("Delete") }, onClick = { onDismiss(); confirmDelete = mode })
            }
            androidx.compose.material3.DropdownMenuItem(text = { Text("New mode from this") }, onClick = { onDismiss(); vm.setMode(mode); vm.newMode() })
        }
    }
    confirmDelete?.let { m ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete \"${m.name}\"?") },
            text = { Text("Photos you took with it keep their look.") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.deleteMode(m.id); confirmDelete = null }) { Text("Delete") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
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
            .glass(RoundedCornerShape(26.dp), c.glass)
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
                .glass(RoundedCornerShape(14.dp), c.glass)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

/** Rack focus in the strip: mark A and B with the focus dial, then pull between them. */
@Composable
private fun RackPills(vm: CameraViewModel, ui: UiState) {
    fun label(d: Float?) = d?.let { ControlRanges.formatFocus(it) } ?: "Set"
    Pill("A · ${label(ui.rackA)}", onClick = vm::setRackA)
    Pill("B · ${label(ui.rackB)}", onClick = vm::setRackB)
    val ready = ui.rackA != null && ui.rackB != null && !ui.pulling
    Pill(if (ui.pulling) "Pulling…" else "Pull", filled = ready) { vm.pullFocus() }
}
