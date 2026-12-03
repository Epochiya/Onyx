package app.onyx.camera.editor

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Texture
import androidx.compose.material.icons.outlined.Camera
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Tonality
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.onyx.camera.ui.components.IconChip
import app.onyx.camera.ui.components.Pill
import app.onyx.camera.ui.components.Segmented
import app.onyx.camera.ui.components.springClick
import app.onyx.camera.ui.theme.LocalOnyx
import app.onyx.camera.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun EditorScreen(vm: EditorViewModel, state: EditorState, onClose: () -> Unit) {
    val c = LocalOnyx.current
    BackHandler(onBack = onClose)
    var comparing by remember { mutableStateOf(false) }
    var panelOpen by remember { mutableStateOf(true) }
    val p = state.params
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.open(uri)
    }
    val choose = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // ---- top bar ----
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconChip(Icons.AutoMirrored.Outlined.ArrowBack, "Back to camera", onClick = onClose)
            IconChip(Icons.Outlined.PhotoLibrary, "Open a photo from your gallery", onClick = choose)
            Spacer(Modifier.weight(1f))
            Dimmed(state.canUndo) { IconChip(Icons.AutoMirrored.Outlined.Undo, "Undo", onClick = vm::undo) }
            Dimmed(state.canRedo) { IconChip(Icons.AutoMirrored.Outlined.Redo, "Redo", onClick = vm::redo) }
            // Hold to see the original.
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (comparing) c.accent else c.surface)
                    .semantics { contentDescription = "Hold to compare with original" }
                    .pointerInput(Unit) {
                        detectTapGestures(onPress = { comparing = true; tryAwaitRelease(); comparing = false })
                    },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Compare, null, tint = if (comparing) c.onAccent else c.text, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.weight(1f))
            Pill(if (state.exporting) "Saving…" else "Export", filled = !state.exporting) { if (!state.exporting) vm.showExport(true) }
        }

        // ---- photo ----
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            when {
                !state.supported -> CenterNote("The editor needs Android 13 or newer.")
                state.uri == null -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    CenterNote("No photo open yet.")
                    Pill("Choose a photo", filled = true, icon = Icons.Outlined.PhotoLibrary, onClick = choose)
                }
                state.loading -> CenterNote("Opening photo…")
                state.preview == null -> CenterNote("Couldn't open this photo.")
                state.tool == Tool.CROP -> CropView(state.preview, p.crop, { vm.preview(p.copy(crop = it)) }, { vm.commit() })
                else -> {
                    val shaped = remember(state.preview, p.crop) { Geometry.apply(state.preview, p.crop) }
                    PhotoPreview(shaped, if (comparing) null else p, state.cube, comparing, state, vm)
                }
            }
            EditorToast(state.message, vm::dismissMessage, Modifier.align(Alignment.TopCenter))
            if (state.showExport) ExportDialog(state, vm)
        }

        // ---- tool panel ----
        // Swipe the handle or the tool bar down to hide the panel, up to bring it back.
        // While open it follows the finger, then springs open or shut.
        val density = LocalDensity.current
        val view = LocalView.current
        val pull = remember { Animatable(0f) }
        val swipeScope = rememberCoroutineScope()
        val closeAt = with(density) { 56.dp.toPx() }
        val openAt = with(density) { 24.dp.toPx() }
        val swipe = Modifier.pointerInput(Unit) {
            val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
            // Gesture timing from the touch events themselves (not the wall clock).
            var firstAt = -1L
            var lastAt = 0L
            detectVerticalDragGestures(
                onDragStart = { tracker.resetTracking(); firstAt = -1L },
                onDragEnd = {
                    // Flick speed in dp/s, so a flick feels the same on every screen density.
                    val v = tracker.calculateVelocity().y / density.density
                    val dy = pull.value
                    // A very fast flick yields only a sample or two, so speed alone can read near zero:
                    // any short swipe done in under 0.2 s also counts as a flick.
                    val quick = firstAt >= 0 && lastAt - firstAt < 200 && kotlin.math.abs(dy) > with(density) { 16.dp.toPx() }
                    val shouldOpen = when {
                        panelOpen -> !(dy > closeAt || v > 500f || (quick && dy > 0f))
                        else -> dy < -openAt || v < -500f || (quick && dy < 0f)
                    }
                    if (shouldOpen != panelOpen) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        panelOpen = shouldOpen
                    }
                    swipeScope.launch { pull.animateTo(0f, Motion.bouncy()) }
                },
                onDragCancel = { swipeScope.launch { pull.animateTo(0f, Motion.bouncy()) } },
            ) { change, dy ->
                change.consume()
                if (firstAt < 0) firstAt = change.previousUptimeMillis
                lastAt = change.uptimeMillis
                tracker.addPosition(change.previousUptimeMillis, change.previousPosition)
                tracker.addPosition(change.uptimeMillis, change.position)
                swipeScope.launch { pull.snapTo(pull.value + dy) }
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .graphicsLayer {
                    // Follows a downward drag; resists an upward one.
                    val p = pull.value
                    translationY = if (p > 0f) p else p * 0.25f
                }
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(c.surface)
                .navigationBarsPadding(),
        ) {
            // Handle: drag it, or tap it, to hide or show the panel and give the photo the room.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .then(swipe)
                    .springClick(if (panelOpen) "Hide panel" else "Show panel", haptic = true) { panelOpen = !panelOpen }
                    .testTag("panel_handle"),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(width = 40.dp, height = 4.dp).clip(RoundedCornerShape(4.dp)).background(c.line))
            }
            AnimatedVisibility(
                visible = panelOpen,
                enter = expandVertically(Motion.snappy()) + fadeIn(Motion.fade(200)),
                exit = shrinkVertically(Motion.snappy()) + fadeOut(Motion.fade(120)),
                modifier = Modifier.testTag("panel_body"),
            ) {
            AnimatedContent(
                targetState = state.tool,
                transitionSpec = {
                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    (slideInHorizontally(Motion.sheet) { it / 4 * dir } + fadeIn(Motion.fade(220))) togetherWith
                        (slideOutHorizontally(Motion.sheet) { -it / 4 * dir } + fadeOut(Motion.fade(120)))
                },
                label = "panel",
                modifier = Modifier.fillMaxWidth().height(278.dp),
            ) { tool ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    when (tool) {
                        Tool.PRESETS -> PresetsPanel(state, vm)
                        Tool.LIGHT -> LightPanel(p, vm)
                        Tool.COLOR -> ColorPanel(p, state, vm)
                        Tool.DETAIL -> DetailPanel(p, vm)
                        Tool.OPTICS -> OpticsPanel(p, vm)
                        Tool.CROP -> CropPanel(p, state.preview, vm)
                        Tool.CURVES -> CurvesPanel(p, vm)
                        Tool.HSL -> HslPanel(p, vm)
                        Tool.GRADING -> GradingPanel(p, vm)
                        Tool.EFFECTS -> EffectsPanel(p, vm)
                    }
                }
            }
            }
            ToolBar(state.tool, highlight = panelOpen, modifier = swipe) { t ->
                // Tapping the open tool hides the panel; any other tool opens it.
                if (t == state.tool) panelOpen = !panelOpen else { vm.setTool(t); panelOpen = true }
            }
        }
    }
}

@Composable
private fun Dimmed(enabled: Boolean, content: @Composable () -> Unit) {
    val a by animateFloatAsState(if (enabled) 1f else 0.35f, Motion.snappy(), label = "dim")
    Box(Modifier.graphicsLayer { alpha = a }) { content() }
}

@Composable
private fun CenterNote(text: String) {
    Text(text, color = LocalOnyx.current.textFaint, fontSize = 14.sp, textAlign = TextAlign.Center)
}

/**
 * The photo with the edit applied live on the GPU. Pinch to zoom (up to 8×) and drag to move;
 * double-tap jumps to 2.5× at that spot and back. Only the visible part is drawn and shaded,
 * so a zoomed view stays sharp.
 *
 * Pro view tools: split before/after with a draggable divider, a clipping overlay, a live
 * histogram, and the white-balance eyedropper (tap while it's armed).
 */
@Composable
private fun PhotoPreview(
    bitmap: Bitmap,
    params: EditParams?,
    cube: GpuCube?,
    comparing: Boolean,
    state: EditorState,
    vm: EditorViewModel,
) {
    val c = LocalOnyx.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var px by remember { mutableStateOf(IntSize.Zero) }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    // Zoom state in "fit" pixels: the photo's size when it just fits the box.
    var zoom by remember(bitmap) { mutableFloatStateOf(1f) }
    var origin by remember(bitmap) { mutableStateOf(Offset.Zero) }
    val zoomAnim = remember(bitmap) { Animatable(0f) }
    // Split divider position, 0..1 across the photo.
    var splitAt by remember { mutableFloatStateOf(0.5f) }
    val picking by rememberUpdatedState(state.picking)

    fun clampOrigin(o: Offset, z: Float): Offset {
        val maxX = px.width * (1f - 1f / z)
        val maxY = px.height * (1f - 1f / z)
        return Offset(o.x.coerceIn(0f, maxX.coerceAtLeast(0f)), o.y.coerceIn(0f, maxY.coerceAtLeast(0f)))
    }

    /** Zoom to [target] keeping the photo point under [focus] (screen px) still. */
    fun zoomAround(focus: Offset, target: Float, from: Float = zoom, fromOrigin: Offset = origin): Offset {
        val point = fromOrigin + focus / from
        return clampOrigin(point - focus / target, target)
    }

    val lut = remember(params?.curveKey) {
        if (params != null && Build.VERSION.SDK_INT >= 33 && Renderer.hasCurves(params)) Renderer.buildLut(params) else null
    }
    val effect = remember(params, px, lut, cube, zoom, origin, state.clipWarn) {
        if (params == null || (params.isShaderIdentity && !state.clipWarn) || px == IntSize.Zero || Build.VERSION.SDK_INT < 33) null
        else Renderer.effect(
            params, px.width.toFloat(), px.height.toFloat(), lut, cube, ZoomView(origin.x, origin.y, zoom), state.clipWarn,
        ).asComposeRenderEffect()
    }

    /** Draws only the visible part of the photo, at screen resolution. */
    fun androidx.compose.ui.graphics.drawscope.DrawScope.visiblePart() {
        val k = bitmap.width / size.width
        val src = IntOffset((origin.x * k).roundToInt(), (origin.y * k).roundToInt())
        val srcSize = IntSize(
            (size.width / zoom * k).roundToInt().coerceIn(1, bitmap.width - src.x),
            (size.height / zoom * k).roundToInt().coerceIn(1, bitmap.height - src.y),
        )
        drawImage(
            image, srcOffset = src, srcSize = srcSize,
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            filterQuality = FilterQuality.High,
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val ratio = bitmap.width.toFloat() / bitmap.height
        val boxRatio = constraints.maxWidth.toFloat() / constraints.maxHeight.coerceAtLeast(1)
        val (w, h) = if (ratio > boxRatio) maxWidth to maxWidth / ratio else maxHeight * ratio to maxHeight
        Box(
            Modifier
                .size(w, h)
                .clip(RoundedCornerShape(14.dp))
                .onSizeChanged { px = it }
                .semantics { contentDescription = "Photo being edited. Pinch to zoom, double-tap to zoom in or out." }
                .testTag("photo")
                .pointerInput(bitmap) {
                    detectTapGestures(
                        onTap = { p ->
                            // Eyedropper: the tapped point, in 0..1 of the whole (shaped) photo.
                            if (picking) {
                                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                                val photo = origin + p / zoom
                                vm.pickNeutral(photo.x / size.width, photo.y / size.height)
                            }
                        },
                        onDoubleTap = { p ->
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            val startZ = zoom
                            val startO = origin
                            val target = if (zoom > 1.05f) 1f else 2.5f
                            val endO = zoomAround(p, target, startZ, startO)
                            scope.launch {
                                zoomAnim.snapTo(0f)
                                zoomAnim.animateTo(1f, Motion.gentle()) {
                                    val t = value
                                    zoom = startZ + (target - startZ) * t
                                    origin = clampOrigin(startO + (endO - startO) * t, zoom)
                                }
                            }
                        },
                    )
                }
                .pointerInput(bitmap) {
                    detectTransformGestures { centroid, pan, zoomChange, _ ->
                        val next = (zoom * zoomChange).coerceIn(1f, 8f)
                        val o = zoomAround(centroid, next) - pan / next
                        zoom = next
                        origin = clampOrigin(o, next)
                    }
                },
        ) {
            if (state.split && !comparing) {
                // Before on the left of the divider, after on the right.
                Canvas(Modifier.fillMaxSize()) { visiblePart() }
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .clip(androidx.compose.foundation.shape.GenericShape { s, _ -> addRect(androidx.compose.ui.geometry.Rect(s.width * splitAt, 0f, s.width, s.height)) })
                        .graphicsLayer { renderEffect = effect },
                ) { visiblePart() }
                SplitHandle(splitAt, onMove = { splitAt = it })
            } else {
                Canvas(Modifier.fillMaxSize().graphicsLayer { renderEffect = effect }) { visiblePart() }
            }

            // Top left: what you're seeing.
            Row(Modifier.align(Alignment.TopStart).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AnimatedVisibility(comparing, enter = fadeIn(Motion.fade(120)), exit = fadeOut(Motion.fade(180))) {
                    PhotoBadge("Before", c.accent, c.onAccent)
                }
                AnimatedVisibility(state.split && !comparing, enter = fadeIn(Motion.fade(120)), exit = fadeOut(Motion.fade(180))) {
                    PhotoBadge("Before | After", Color(0xB3000000), Color.White)
                }
                AnimatedVisibility(state.picking, enter = fadeIn(Motion.fade(120)), exit = fadeOut(Motion.fade(180))) {
                    PhotoBadge("Tap something grey", c.accent, c.onAccent)
                }
                AnimatedVisibility(zoom > 1.01f, enter = fadeIn(Motion.fade(120)), exit = fadeOut(Motion.fade(180))) {
                    Box(Modifier.springClick("Zoom ${"%.1f".format(zoom)}×. Tap to fit") {
                        val startZ = zoom; val startO = origin
                        scope.launch {
                            zoomAnim.snapTo(0f)
                            zoomAnim.animateTo(1f, Motion.gentle()) {
                                zoom = startZ + (1f - startZ) * value
                                origin = clampOrigin(startO * (1f - value), zoom)
                            }
                        }
                    }) {
                        PhotoBadge("${"%.1f".format(zoom)}×  Fit", Color(0xB3000000), Color.White)
                    }
                }
            }

            // Top right: view tools.
            Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ViewToggle("Histogram", state.showHistogram, vm::toggleHistogram) { HistogramIcon(it) }
                ViewToggle("Clipping warning", state.clipWarn, vm::toggleClipWarn) { ClipIcon(it) }
                ViewToggle("Split before and after", state.split, vm::toggleSplit) { SplitIcon(it) }
            }

            // Bottom left: live histogram.
            val hist = state.histogram
            AnimatedVisibility(
                state.showHistogram && hist != null,
                enter = fadeIn(Motion.fade(160)), exit = fadeOut(Motion.fade(160)),
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
            ) { if (hist != null) HistogramView(hist, onTapClip = vm::toggleClipWarn) }
        }
    }
}

/** The split divider: a line with a round grip; drag it sideways. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.SplitHandle(at: Float, onMove: (Float) -> Unit) {
    val move by rememberUpdatedState(onMove)
    val pos by rememberUpdatedState(at)
    Canvas(
        Modifier
            .fillMaxSize()
            .testTag("split_handle")
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, dx ->
                    change.consume()
                    move((pos + dx / size.width).coerceIn(0.02f, 0.98f))
                }
            },
    ) {
        val x = size.width * at
        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
        drawCircle(Color.White, 14.dp.toPx(), Offset(x, size.height / 2))
        drawCircle(Color.Black.copy(alpha = 0.5f), 14.dp.toPx(), Offset(x, size.height / 2), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        // Two little arrows on the grip.
        val y = size.height / 2
        val a = 4.dp.toPx()
        drawLine(Color.Black, Offset(x - a * 1.6f, y), Offset(x - a * 0.6f, y - a), 1.5.dp.toPx())
        drawLine(Color.Black, Offset(x - a * 1.6f, y), Offset(x - a * 0.6f, y + a), 1.5.dp.toPx())
        drawLine(Color.Black, Offset(x + a * 1.6f, y), Offset(x + a * 0.6f, y - a), 1.5.dp.toPx())
        drawLine(Color.Black, Offset(x + a * 1.6f, y), Offset(x + a * 0.6f, y + a), 1.5.dp.toPx())
    }
}

/** A small frosted round toggle for the photo's view tools. */
@Composable
private fun ViewToggle(label: String, on: Boolean, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    val bg by animateColorAsState(if (on) Color.White else Color(0x8C000000), Motion.snappy(), label = "vt")
    val fg = if (on) Color.Black else Color.White
    Box(
        Modifier
            .size(36.dp)
            .springClick(label, onClick = onClick)
            .clip(CircleShape)
            .background(bg)
            .semantics { stateDescription = if (on) "On" else "Off" },
        contentAlignment = Alignment.Center,
    ) { icon(fg) }
}

@Composable
private fun HistogramIcon(tint: Color) = Canvas(Modifier.size(18.dp)) {
    val hs = listOf(0.3f, 0.6f, 0.9f, 0.5f, 0.75f, 0.35f)
    val w = size.width / hs.size
    hs.forEachIndexed { i, v -> drawRect(tint, Offset(i * w + 1, size.height * (1 - v)), androidx.compose.ui.geometry.Size(w - 2, size.height * v)) }
}

@Composable
private fun ClipIcon(tint: Color) = Canvas(Modifier.size(18.dp)) {
    val p = androidx.compose.ui.graphics.Path().apply { moveTo(size.width / 2, 1f); lineTo(size.width - 1, size.height - 1); lineTo(1f, size.height - 1); close() }
    drawPath(p, tint, style = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx()))
    drawLine(tint, Offset(size.width / 2, size.height * 0.4f), Offset(size.width / 2, size.height * 0.66f), 1.8.dp.toPx())
}

@Composable
private fun SplitIcon(tint: Color) = Canvas(Modifier.size(18.dp)) {
    drawRect(tint, style = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx()))
    drawRect(tint, Offset(size.width / 2, 0f), androidx.compose.ui.geometry.Size(size.width / 2, size.height))
}

/** RGB histogram with luminance on top; the corner triangles light up when the ends clip (tap them). */
@Composable
private fun HistogramView(h: Histogram, onTapClip: () -> Unit) {
    Box(
        Modifier
            .size(width = 136.dp, height = 64.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0x99000000))
            .springClick("Histogram. Tap for the clipping warning", onClick = onTapClip)
            .padding(6.dp)
            .testTag("histogram"),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            fun curve(bins: FloatArray, col: Color) {
                val path = androidx.compose.ui.graphics.Path()
                val n = bins.size
                path.moveTo(0f, size.height)
                for (i in 0 until n) path.lineTo(i / (n - 1f) * size.width, size.height * (1f - bins[i]))
                path.lineTo(size.width, size.height); path.close()
                drawPath(path, col, blendMode = androidx.compose.ui.graphics.BlendMode.Screen)
            }
            curve(h.r, Color(0xB3FF4D4D))
            curve(h.g, Color(0xB34DFF6A))
            curve(h.b, Color(0xB34D7CFF))
            curve(h.l, Color(0x55FFFFFF))
            val t = 6.dp.toPx()
            if (h.clipLow > 0.002f) drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(0f, 0f); lineTo(t, 0f); lineTo(0f, t); close() }, Color(0xFF4D7CFF))
            if (h.clipHigh > 0.002f) drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(size.width, 0f); lineTo(size.width - t, 0f); lineTo(size.width, t); close() }, Color(0xFFFF4D4D))
        }
    }
}

@Composable
private fun PhotoBadge(text: String, bg: Color, fg: Color) {
    Text(
        text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

// ---------------- panels ----------------

@Composable
private fun PanelTitle(text: String, action: String? = null, onAction: () -> Unit = {}) {
    val c = LocalOnyx.current
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(
                action, color = c.textDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .springClick(onClick = onAction)
                    .clip(RoundedCornerShape(999.dp))
                    .background(c.surface2)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun PresetsPanel(state: EditorState, vm: EditorViewModel) {
    val c = LocalOnyx.current
    PanelTitle("Presets", "Reset all", vm::resetAll)
    // Copy this photo's look and paste it onto another (the crop stays with each photo).
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 10.dp)) {
        Pill("Copy settings", onClick = vm::copySettings)
        if (state.copied != null) Pill("Paste settings", filled = true, onClick = vm::pasteSettings)
    }
    val thumb = remember(state.preview) {
        state.preview?.let { b ->
            val k = 220f / maxOf(b.width, b.height)
            Bitmap.createScaledBitmap(b, (b.width * k).roundToInt().coerceAtLeast(1), (b.height * k).roundToInt().coerceAtLeast(1), true)
        }
    }
    var naming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }

    SectionLabel("YOURS")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Save the current look as a new preset.
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.springClick("Save current look as preset") { naming = true }) {
            Box(
                Modifier.size(88.dp).clip(RoundedCornerShape(16.dp)).border(1.5.dp, c.line, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Add, null, tint = c.accent, modifier = Modifier.size(28.dp)) }
            Text("Save look", color = c.textDim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
        }
        state.userPresets.forEach { preset ->
            PresetCard(preset, thumb, state, onApply = { vm.applyPreset(preset) }, onLongPress = { deleting = preset.name })
        }
    }
    if (state.userPresets.isNotEmpty()) {
        Text("Long-press one of yours to delete it.", color = c.textFaint, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }
    Spacer(Modifier.height(10.dp))
    SectionLabel("BUILT IN")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BUILT_IN_PRESETS.forEach { preset ->
            PresetCard(preset, thumb, state, onApply = { vm.applyPreset(preset) }, onLongPress = null)
        }
    }

    if (naming) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Save as preset") },
            text = {
                OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("Name") })
            },
            confirmButton = {
                TextButton(onClick = { vm.savePreset(name); naming = false }, enabled = name.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }
    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"$target\"?") },
            text = { Text("Photos you already edited with it keep their look.") },
            confirmButton = { TextButton(onClick = { vm.deletePreset(target); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text, color = LocalOnyx.current.textFaint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.sp, modifier = Modifier.padding(bottom = 8.dp),
    )
}

@Composable
private fun PresetCard(preset: Preset, thumb: Bitmap?, state: EditorState, onApply: () -> Unit, onLongPress: (() -> Unit)?) {
    val c = LocalOnyx.current
    val on = state.params.look == preset.params.look
    val ring by animateColorAsState(if (on) c.accent else Color.Transparent, Motion.snappy(), label = "presetRing")
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .semantics { contentDescription = "Preset ${preset.name}" }
            .pointerInput(preset) { detectTapGestures(onTap = { onApply() }, onLongPress = onLongPress?.let { f -> { _ -> f() } }) },
    ) {
        Box(
            Modifier
                .size(88.dp)
                .clip(RoundedCornerShape(16.dp))
                .border(2.5.dp, ring, RoundedCornerShape(16.dp))
                .padding(4.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(c.surface2),
        ) {
            if (thumb != null) PresetThumb(thumb, preset.params, state.cube)
        }
        Text(
            preset.name, color = if (on) c.accent else c.textDim, fontSize = 12.sp, maxLines = 1,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp).width(88.dp), textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PresetThumb(thumb: Bitmap, params: EditParams, cube: GpuCube?) {
    var px by remember { mutableStateOf(IntSize.Zero) }
    val effect = remember(params, px, cube) {
        if (params.isShaderIdentity || px == IntSize.Zero || Build.VERSION.SDK_INT < 33) null
        else Renderer.effect(params, px.width.toFloat(), px.height.toFloat(), null, cube).asComposeRenderEffect()
    }
    Image(
        remember(thumb) { thumb.asImageBitmap() }, null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().onSizeChanged { px = it }.graphicsLayer { renderEffect = effect },
    )
}

@Composable
private fun LightPanel(p: EditParams, vm: EditorViewModel) {
    PanelTitle("Light")
    AdjustSlider("Exposure", p.exposure, { vm.preview(p.copy(exposure = it)) }, { vm.commit() }, -4f, 4f, display = ::stopsLabel)
    AdjustSlider("Contrast", p.contrast, { vm.preview(p.copy(contrast = it)) }, { vm.commit() })
    AdjustSlider("Highlights", p.highlights, { vm.preview(p.copy(highlights = it)) }, { vm.commit() })
    AdjustSlider("Shadows", p.shadows, { vm.preview(p.copy(shadows = it)) }, { vm.commit() })
    AdjustSlider("Whites", p.whites, { vm.preview(p.copy(whites = it)) }, { vm.commit() })
    AdjustSlider("Blacks", p.blacks, { vm.preview(p.copy(blacks = it)) }, { vm.commit() })
}

@Composable
private fun ColorPanel(p: EditParams, state: EditorState, vm: EditorViewModel) {
    val c = LocalOnyx.current
    val importLut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importLut(uri)
    }
    var deleting by remember { mutableStateOf<String?>(null) }
    PanelTitle("Color")
    Segmented(listOf("Color", "Black & white"), if (p.mono) 1 else 0, height = 34.dp, onSelect = { vm.commit(p.copy(mono = it == 1)) })
    Spacer(Modifier.height(8.dp))
    // White balance by eyedropper: tap something that should be neutral grey.
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("White balance", color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Pill(if (state.picking) "Tap the photo…" else "Pick neutral", filled = state.picking, icon = Icons.Outlined.Colorize) { vm.armPicker() }
    }
    AdjustSlider(
        "Temperature", p.temp, { vm.preview(p.copy(temp = it)) }, { vm.commit() },
        track = Brush.horizontalGradient(listOf(Color(0xFF4A8CE6), Color(0xFFD9D9D9), Color(0xFFE6B84A))),
    )
    AdjustSlider(
        "Tint", p.tint, { vm.preview(p.copy(tint = it)) }, { vm.commit() },
        track = Brush.horizontalGradient(listOf(Color(0xFF5AC46C), Color(0xFFD9D9D9), Color(0xFFD45AC4))),
    )
    AdjustSlider("Vibrance", p.vibrance, { vm.preview(p.copy(vibrance = it)) }, { vm.commit() })
    AdjustSlider("Saturation", p.saturation, { vm.preview(p.copy(saturation = it)) }, { vm.commit() })

    // ---- Calibration ----
    Spacer(Modifier.height(12.dp))
    SectionLabel("CALIBRATION")
    run {
        val q = p.pro
        fun set(n: ProParams) = vm.preview(p.copy(pro = n))
        val redTrack = Brush.horizontalGradient(listOf(Color(0xFFE05AB8), Color(0xFFE25B5B), Color(0xFFE8955A)))
        val greenTrack = Brush.horizontalGradient(listOf(Color(0xFFE6CF5A), Color(0xFF6CC46C), Color(0xFF5EC8D8)))
        val blueTrack = Brush.horizontalGradient(listOf(Color(0xFF5EC8D8), Color(0xFF5A7FE6), Color(0xFF9C6CE6)))
        AdjustSlider("Red hue", q.calRedHue, { set(q.copy(calRedHue = it)) }, { vm.commit() }, track = redTrack)
        AdjustSlider("Red saturation", q.calRedSat, { set(q.copy(calRedSat = it)) }, { vm.commit() })
        AdjustSlider("Green hue", q.calGreenHue, { set(q.copy(calGreenHue = it)) }, { vm.commit() }, track = greenTrack)
        AdjustSlider("Green saturation", q.calGreenSat, { set(q.copy(calGreenSat = it)) }, { vm.commit() })
        AdjustSlider("Blue hue", q.calBlueHue, { set(q.copy(calBlueHue = it)) }, { vm.commit() }, track = blueTrack)
        AdjustSlider("Blue saturation", q.calBlueSat, { set(q.copy(calBlueSat = it)) }, { vm.commit() })
        Text("Shifts the camera's red, green and blue primaries: how every colour is built.", color = c.textFaint, fontSize = 12.sp)
    }

    // ---- LUT ----
    Spacer(Modifier.height(12.dp))
    SectionLabel("LUT")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LutChip("None", p.lut == null, onTap = { vm.commit(p.copy(lut = null)) })
        state.luts.forEach { name ->
            LutChip(name, p.lut == name, onTap = { vm.commit(p.copy(lut = name)) }, onLong = { deleting = name })
        }
        LutChip("+ Import .cube", false, onTap = { importLut.launch(arrayOf("*/*")) })
    }
    if (p.lut != null) {
        Spacer(Modifier.height(6.dp))
        AdjustSlider(
            "Strength", p.lutAmount, { vm.preview(p.copy(lutAmount = it)) }, { vm.commit() },
            min = 0f, max = 1f, default = 1f, display = { "${(it * 100).roundToInt()}%" },
        )
    }
    if (state.luts.isNotEmpty()) {
        Text("Long-press a LUT to remove it.", color = c.textFaint, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    }
    deleting?.let { target ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Remove \"$target\"?") },
            text = { Text("It's deleted from Onyx. Photos using it go back to no LUT.") },
            confirmButton = { TextButton(onClick = { vm.deleteLut(target); deleting = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun LutChip(text: String, on: Boolean, onTap: () -> Unit, onLong: (() -> Unit)? = null) {
    val c = LocalOnyx.current
    val bg by animateColorAsState(if (on) c.accent else c.surface2, Motion.snappy(), label = "lutBg")
    val fg by animateColorAsState(if (on) c.onAccent else c.text, Motion.snappy(), label = "lutFg")
    Text(
        text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .pointerInput(text, on) { detectTapGestures(onTap = { onTap() }, onLongPress = onLong?.let { f -> { _ -> f() } }) }
            .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

@Composable
private fun DetailPanel(p: EditParams, vm: EditorViewModel) {
    val q = p.pro
    fun set(n: ProParams) = vm.preview(p.copy(pro = n))
    val pct: (Float) -> String = { "${(it * 100).roundToInt()}" }
    PanelTitle("Detail", "Reset") { vm.commit(p.copy(clarity = 0f, texture = 0f, dehaze = 0f, pro = q.copy(sharpen = 0f, sharpenRadius = 1f, sharpenMask = 0f, nrLuma = 0f, nrColor = 0f))) }
    SectionLabel("SHARPENING")
    AdjustSlider("Amount", q.sharpen, { set(q.copy(sharpen = it)) }, { vm.commit() }, min = 0f, max = 1f, display = pct)
    AdjustSlider("Radius", q.sharpenRadius, { set(q.copy(sharpenRadius = it)) }, { vm.commit() }, min = 0.5f, max = 3f, default = 1f, display = { String.format(java.util.Locale.US, "%.1f px", it) })
    AdjustSlider("Masking", q.sharpenMask, { set(q.copy(sharpenMask = it)) }, { vm.commit() }, min = 0f, max = 1f, display = pct)
    Hint("Masking keeps flat areas like sky and skin smooth while edges get sharper.")
    SectionLabel("NOISE REDUCTION")
    AdjustSlider("Luminance", q.nrLuma, { set(q.copy(nrLuma = it)) }, { vm.commit() }, min = 0f, max = 1f, display = pct)
    AdjustSlider("Colour", q.nrColor, { set(q.copy(nrColor = it)) }, { vm.commit() }, min = 0f, max = 1f, display = pct)
    SectionLabel("PRESENCE")
    AdjustSlider("Clarity", p.clarity, { vm.preview(p.copy(clarity = it)) }, { vm.commit() })
    AdjustSlider("Texture", p.texture, { vm.preview(p.copy(texture = it)) }, { vm.commit() })
    AdjustSlider("Dehaze", p.dehaze, { vm.preview(p.copy(dehaze = it)) }, { vm.commit() })
}

@Composable
private fun OpticsPanel(p: EditParams, vm: EditorViewModel) {
    val q = p.pro
    fun set(n: ProParams) = vm.preview(p.copy(pro = n))
    PanelTitle("Optics", "Reset") { vm.commit(p.copy(pro = q.copy(distortion = 0f, chroma = 0f, lensVignette = 0f))) }
    AdjustSlider("Distortion", q.distortion, { set(q.copy(distortion = it)) }, { vm.commit() })
    Hint("Right straightens barrel bulge (wide lenses); left fixes pincushion.")
    AdjustSlider("Chromatic aberration", q.chroma, { set(q.copy(chroma = it)) }, { vm.commit() })
    Hint("Zoom in on a high-contrast edge near a corner and slide until the purple or green fringe disappears.")
    AdjustSlider("Lens vignetting", q.lensVignette, { set(q.copy(lensVignette = it)) }, { vm.commit() })
    Hint("Right brightens corners the lens darkened.")
}

@Composable
private fun Hint(text: String) {
    Text(text, color = LocalOnyx.current.textFaint, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(bottom = 6.dp))
}

@Composable
private fun CurvesPanel(p: EditParams, vm: EditorViewModel) {
    val c = LocalOnyx.current
    var ch by remember { mutableIntStateOf(0) }
    val channel = CurveChannel.entries[ch]
    val color = when (channel) {
        CurveChannel.RGB -> c.text
        CurveChannel.RED -> Color(0xFFF08A8A)
        CurveChannel.GREEN -> Color(0xFF8AD69A)
        CurveChannel.BLUE -> Color(0xFF8AAEF0)
    }
    var parametric by remember { mutableStateOf(false) }
    PanelTitle("Curves", "Reset curve") {
        vm.commit(if (parametric) p.copy(pro = p.pro.copy(pHighlights = 0f, pLights = 0f, pDarks = 0f, pShadows = 0f)) else p.copy(curves = p.curves - channel))
    }
    Segmented(listOf("Point", "Parametric"), if (parametric) 1 else 0, height = 32.dp, onSelect = { parametric = it == 1 })
    Spacer(Modifier.height(8.dp))
    if (parametric) {
        val q = p.pro
        fun set(n: ProParams) = vm.preview(p.copy(pro = n))
        AdjustSlider("Highlights", q.pHighlights, { set(q.copy(pHighlights = it)) }, { vm.commit() })
        AdjustSlider("Lights", q.pLights, { set(q.copy(pLights = it)) }, { vm.commit() })
        AdjustSlider("Darks", q.pDarks, { set(q.copy(pDarks = it)) }, { vm.commit() })
        AdjustSlider("Shadows", q.pShadows, { set(q.copy(pShadows = it)) }, { vm.commit() })
        Text("Pushes four tonal regions up or down; it runs before the point curve.", color = c.textFaint, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        return
    }
    Segmented(CurveChannel.entries.map { it.label }, ch, height = 34.dp, onSelect = { ch = it })
    Spacer(Modifier.height(10.dp))
    CurveEditor(
        points = p.curve(channel),
        color = color,
        onChange = { pts -> vm.preview(p.copy(curves = p.curves + (channel to pts))) },
        onCommit = { vm.commit() },
    )
    Text(
        "Touch the line to add a point. Drag a point off the top or bottom to remove it.",
        color = c.textFaint, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun HslPanel(p: EditParams, vm: EditorViewModel) {
    val c = LocalOnyx.current
    var band by remember { mutableIntStateOf(0) }
    val b = HslBand.entries[band]
    fun set(list: List<Float>, v: Float) = list.toMutableList().also { it[band] = v }
    PanelTitle("HSL mix · ${b.label}", "Reset ${b.label.lowercase()}") {
        vm.commit(p.copy(hslHue = set(p.hslHue, 0f), hslSat = set(p.hslSat, 0f), hslLum = set(p.hslLum, 0f)))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        HslBand.entries.forEachIndexed { i, hb ->
            val on = i == band
            val ring by animateColorAsState(if (on) c.text else Color.Transparent, Motion.snappy(), label = "band")
            val s by animateFloatAsState(if (on) 1.15f else 1f, Motion.bouncy(), label = "bandScale")
            Box(
                Modifier
                    .size(36.dp)
                    .graphicsLayer { scaleX = s; scaleY = s }
                    .springClick(hb.label) { band = i }
                    .clip(CircleShape)
                    .border(2.dp, ring, CircleShape)
                    .padding(5.dp)
                    .clip(CircleShape)
                    .background(Color(hb.swatch)),
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    AdjustSlider("Hue", p.hslHue[band], { vm.preview(p.copy(hslHue = set(p.hslHue, it))) }, { vm.commit() })
    AdjustSlider("Saturation", p.hslSat[band], { vm.preview(p.copy(hslSat = set(p.hslSat, it))) }, { vm.commit() })
    AdjustSlider("Luminance", p.hslLum[band], { vm.preview(p.copy(hslLum = set(p.hslLum, it))) }, { vm.commit() })
}

@Composable
private fun GradingPanel(p: EditParams, vm: EditorViewModel) {
    PanelTitle("Color grading", "Reset") {
        vm.commit(p.copy(shadowWheel = Wheel(), midWheel = Wheel(), highWheel = Wheel(), gradeBlend = 0.5f, gradeBalance = 0f))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        GradeWheel("Shadows", p.shadowWheel, { vm.preview(p.copy(shadowWheel = it)) }, { vm.commit() }, Modifier.weight(1f))
        GradeWheel("Midtones", p.midWheel, { vm.preview(p.copy(midWheel = it)) }, { vm.commit() }, Modifier.weight(1f))
        GradeWheel("Highlights", p.highWheel, { vm.preview(p.copy(highWheel = it)) }, { vm.commit() }, Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
    AdjustSlider(
        "Blending", p.gradeBlend, { vm.preview(p.copy(gradeBlend = it)) }, { vm.commit() },
        min = 0f, max = 1f, default = 0.5f, display = { "${(it * 100).roundToInt()}" },
    )
    AdjustSlider("Balance", p.gradeBalance, { vm.preview(p.copy(gradeBalance = it)) }, { vm.commit() })
}

@Composable
private fun EffectsPanel(p: EditParams, vm: EditorViewModel) {
    val q = p.pro
    fun set(n: ProParams) = vm.preview(p.copy(pro = n))
    val pct: (Float) -> String = { "${(it * 100).roundToInt()}" }
    PanelTitle("Effects")
    SectionLabel("VIGNETTE")
    AdjustSlider("Amount", p.vignette, { vm.preview(p.copy(vignette = it)) }, { vm.commit() })
    AdjustSlider("Midpoint", q.vigMid, { set(q.copy(vigMid = it)) }, { vm.commit() }, min = 0f, max = 1f, default = 0.5f, display = pct)
    AdjustSlider("Feather", q.vigFeather, { set(q.copy(vigFeather = it)) }, { vm.commit() }, min = 0f, max = 1f, default = 0.5f, display = pct)
    AdjustSlider("Roundness", q.vigRound, { set(q.copy(vigRound = it)) }, { vm.commit() })
    SectionLabel("GRAIN")
    AdjustSlider("Amount", p.grain, { vm.preview(p.copy(grain = it)) }, { vm.commit() }, min = 0f, max = 1f, display = pct)
    AdjustSlider("Size", q.grainSize, { set(q.copy(grainSize = it)) }, { vm.commit() }, min = 0f, max = 1f, default = 0.35f, display = pct)
    AdjustSlider("Roughness", q.grainRough, { set(q.copy(grainRough = it)) }, { vm.commit() }, min = 0f, max = 1f, default = 0.5f, display = pct)
    SectionLabel("FILM")
    AdjustSlider("Bloom", q.bloom, { set(q.copy(bloom = it)) }, { vm.commit() }, min = 0f, max = 1f, display = pct)
    Hint("A warm glow around highlights, like light spreading in film.")
    AdjustSlider("Fade", q.fade, { set(q.copy(fade = it)) }, { vm.commit() }, min = 0f, max = 1f, display = pct)
}

// ---------------- tool bar & toast ----------------

private val Tool.icon: ImageVector
    get() = when (this) {
        Tool.PRESETS -> Icons.Outlined.AutoAwesome
        Tool.LIGHT -> Icons.Outlined.WbSunny
        Tool.COLOR -> Icons.Outlined.Palette
        Tool.DETAIL -> Icons.Outlined.Texture
        Tool.OPTICS -> Icons.Outlined.Camera
        Tool.CROP -> Icons.Outlined.Crop
        Tool.CURVES -> Icons.AutoMirrored.Outlined.ShowChart
        Tool.HSL -> Icons.Outlined.Tonality
        Tool.GRADING -> Icons.Outlined.Contrast
        Tool.EFFECTS -> Icons.Outlined.BlurOn
    }

@Composable
private fun ToolBar(selected: Tool, highlight: Boolean, modifier: Modifier = Modifier, onSelect: (Tool) -> Unit) {
    val c = LocalOnyx.current
    Row(
        modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Tool.entries.forEach { t ->
            val on = t == selected
            val bg by animateColorAsState(if (on && highlight) c.surface2 else Color.Transparent, Motion.snappy(), label = "toolBg")
            val fg by animateColorAsState(if (on) c.accent else c.textFaint, Motion.snappy(), label = "toolFg")
            val lift by animateFloatAsState(if (on) -3f else 0f, Motion.bouncy(), label = "toolLift")
            Column(
                Modifier
                    .width(66.dp)
                    .height(58.dp)
                    .springClick(t.label) { onSelect(t) }
                    .clip(RoundedCornerShape(14.dp))
                    .background(bg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(t.icon, null, tint = fg, modifier = Modifier.size(22.dp).graphicsLayer { translationY = lift * density })
                Text(t.label, color = fg, fontSize = 11.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun EditorToast(message: String?, onDismiss: () -> Unit, modifier: Modifier) {
    val c = LocalOnyx.current
    LaunchedEffect(message) { if (message != null) { delay(3000); onDismiss() } }
    AnimatedVisibility(
        visible = message != null,
        enter = slideInVertically(Motion.sheet) { -it } + fadeIn(),
        exit = slideOutVertically(Motion.sheet) { -it } + fadeOut(),
        modifier = modifier,
    ) {
        Text(
            message ?: "", color = c.text, fontSize = 13.sp,
            modifier = Modifier
                .padding(top = 8.dp)
                .springClick(onClick = onDismiss)
                .clip(RoundedCornerShape(14.dp))
                .background(c.surface)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

/** Export options: format, quality and size, then save a copy. */
@Composable
private fun ExportDialog(state: EditorState, vm: EditorViewModel) {
    val o = state.exportOptions
    val sizes = listOf(0 to "Full", 4096 to "4096", 2048 to "2048", 1080 to "1080")
    AlertDialog(
        onDismissRequest = { vm.showExport(false) },
        title = { Text("Export a copy") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Format", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Segmented(ExportFormat.entries.map { it.label }, o.format.ordinal, height = 34.dp, onSelect = {
                    vm.setExportOptions(o.copy(format = ExportFormat.entries[it]))
                })
                if (o.format == ExportFormat.JPEG) {
                    AdjustSlider(
                        "Quality", o.quality.toFloat(), { vm.setExportOptions(o.copy(quality = it.roundToInt())) }, {},
                        min = 60f, max = 100f, default = 95f, display = { "${it.roundToInt()}" }, detent = 0.01f,
                    )
                } else {
                    Text("Lossless: every pixel kept, larger file.", fontSize = 12.sp, color = LocalOnyx.current.textFaint)
                }
                Text("Long edge", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Segmented(sizes.map { it.second }, sizes.indexOfFirst { it.first == o.maxEdge }.coerceAtLeast(0), height = 34.dp, onSelect = {
                    vm.setExportOptions(o.copy(maxEdge = sizes[it].first))
                })
                Text("Saved to DCIM/Onyx. The original stays untouched.", fontSize = 12.sp, color = LocalOnyx.current.textFaint)
            }
        },
        confirmButton = { TextButton(onClick = { vm.showExport(false); vm.export() }) { Text("Export") } },
        dismissButton = { TextButton(onClick = { vm.showExport(false) }) { Text("Cancel") } },
    )
}
