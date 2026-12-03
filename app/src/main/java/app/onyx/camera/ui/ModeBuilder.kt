package app.onyx.camera.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.onyx.camera.camera.Lens
import app.onyx.camera.data.Base
import app.onyx.camera.data.Level
import app.onyx.camera.data.PhotoFormat
import app.onyx.camera.data.ShootMode
import app.onyx.camera.data.StripItem
import app.onyx.camera.editor.BUILT_IN_PRESETS
import app.onyx.camera.editor.Library
import app.onyx.camera.editor.Preset
import app.onyx.camera.ui.components.IconChip
import app.onyx.camera.ui.components.Pill
import app.onyx.camera.ui.components.Segmented
import app.onyx.camera.ui.components.springClick
import app.onyx.camera.ui.theme.LocalOnyx
import app.onyx.camera.ui.theme.Motion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Build a mode from parts: how it exposes, what it saves, its look, processing,
 * on-screen controls and starting lens. Sections pop in one after another.
 */
@Composable
fun ModeBuilder(vm: CameraViewModel, start: ShootMode, lenses: List<Lens>, existing: Boolean) {
    val c = LocalOnyx.current
    val context = LocalContext.current
    var m by remember(start.id) { mutableStateOf(start) }
    var confirmDelete by remember { mutableStateOf(false) }
    BackHandler { vm.closeBuilder() }

    // Your presets join the built-in looks.
    val looks: List<Preset> by produceState(BUILT_IN_PRESETS.drop(1)) {
        val mine = withContext(Dispatchers.IO) { Library.readPresets(context) }
        value = BUILT_IN_PRESETS.drop(1) + mine
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip(Icons.Outlined.Close, "Cancel") { vm.closeBuilder() }
            Spacer(Modifier.width(12.dp))
            Text(if (existing) "Edit mode" else "New mode", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Pill("Save", filled = true) {
                // A manual-only control can't stay on a mode that isn't manual.
                val strip = if (m.base == Base.MANUAL) m.strip else m.strip.filter { !it.manualOnly }
                vm.saveMode(m.copy(name = m.name.trim().ifEmpty { "My mode" }.take(18), strip = strip))
            }
        }

        BuilderCard("NAME", 0) {
            OutlinedTextField(
                m.name, { m = m.copy(name = it.take(18)) },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("Shown in the mode carousel") },
            )
        }

        BuilderCard("EXPOSURE", 1) {
            Segmented(Base.entries.map { it.label }, m.base.ordinal, onSelect = { m = m.copy(base = Base.entries[it]) })
            Hint(
                when (m.base) {
                    Base.AUTO -> "The camera sets everything. Point and shoot."
                    Base.MANUAL -> "ISO, shutter, white balance and focus dials."
                    Base.NIGHT -> "Automatic, but allowed long shutter speeds for low light. Hold still."
                },
            )
        }

        BuilderCard("SAVES AS", 2) {
            val options = listOf<PhotoFormat?>(null) + PhotoFormat.entries
            Segmented(
                options.map { it?.badge?.replace(" + ", "+") ?: "Default" },
                options.indexOf(m.format).coerceAtLeast(0),
                onSelect = { m = m.copy(format = options[it]) },
            )
            Hint(if (m.format == null) "Uses the format chosen in Settings." else m.format!!.hint)
        }

        BuilderCard("LOOK", 3) {
            ChipRow {
                Chip("None", m.look == null) { m = m.copy(look = null, lookName = null) }
                looks.forEach { p ->
                    Chip(p.name, m.lookName == p.name) { m = m.copy(look = p.params.look, lookName = p.name) }
                }
            }
            Hint("Shown live in the viewfinder and saved with each photo as an edit you can undo. The file itself stays untouched.")
        }

        BuilderCard("PROCESSING", 4) {
            val levels = listOf<Level?>(null) + Level.entries
            Text("Noise reduction", color = c.text, fontSize = 14.sp)
            Segmented(levels.map { it?.label ?: "Lens" }, levels.indexOf(m.noise).coerceAtLeast(0), height = 34.dp, onSelect = { m = m.copy(noise = levels[it]) })
            Spacer(Modifier.height(6.dp))
            Text("Sharpening", color = c.text, fontSize = 14.sp)
            Segmented(levels.map { it?.label ?: "Lens" }, levels.indexOf(m.sharpen).coerceAtLeast(0), height = 34.dp, onSelect = { m = m.copy(sharpen = levels[it]) })
            Hint("\"Lens\" follows each lens's setting in Settings.")
        }

        BuilderCard("CONTROLS ON SCREEN", 5) {
            ChipRow {
                StripItem.entries.forEach { item ->
                    val allowed = !item.manualOnly || m.base == Base.MANUAL
                    val on = item in m.strip
                    Chip(item.label, on, enabled = allowed) {
                        m = m.copy(strip = if (on) m.strip - item else m.strip + item)
                    }
                }
            }
            Hint("In the order you pick them. Long-press the strip on the camera to rearrange later.")
        }

        BuilderCard("OPENS ON", 6) {
            ChipRow {
                Chip("Current lens", m.lens == null) { m = m.copy(lens = null) }
                lenses.forEach { l -> Chip("${l.label}×", m.lens == l.key) { m = m.copy(lens = l.key) } }
            }
        }

        if (existing) {
            Text(
                "Delete this mode", color = c.textDim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.springClick("Delete this mode") { confirmDelete = true }.padding(vertical = 8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete \"${m.name}\"?") },
            text = { Text("Photos you took with it keep their look.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteMode(m.id) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** A titled card that pops in a beat after the one above. */
@Composable
private fun BuilderCard(title: String, index: Int, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalOnyx.current
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(70L * index); enter.animateTo(1f, Motion.bouncy()) }
    Column(
        Modifier.graphicsLayer {
            alpha = enter.value.coerceIn(0f, 1f)
            val s = 0.92f + 0.08f * enter.value
            scaleX = s; scaleY = s
            translationY = (1f - enter.value) * 50f
        },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = c.textFaint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, modifier = Modifier.padding(horizontal = 4.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = LocalOnyx.current.textFaint, fontSize = 12.sp, lineHeight = 17.sp)
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun Chip(text: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalOnyx.current
    val bg by animateColorAsState(if (on) c.accent else c.surface2, Motion.snappy(), label = "chipBg")
    val fg by animateColorAsState(if (on) c.onAccent else if (enabled) c.text else c.textFaint, Motion.snappy(), label = "chipFg")
    Text(
        text, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
        modifier = Modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .springClick(text) { if (enabled) onClick() }
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, if (on) c.accent else c.line, RoundedCornerShape(999.dp))
            .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}
