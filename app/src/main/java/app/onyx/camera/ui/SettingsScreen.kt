package app.onyx.camera.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import app.onyx.camera.camera.PhoneProfile
import kotlinx.coroutines.delay
import app.onyx.camera.data.Accent
import app.onyx.camera.data.AppSettings
import app.onyx.camera.data.Level
import app.onyx.camera.data.PhotoFormat
import app.onyx.camera.data.ThemeMode
import app.onyx.camera.ui.components.IconChip
import app.onyx.camera.ui.components.Segmented
import app.onyx.camera.ui.components.springClick
import app.onyx.camera.ui.theme.LocalOnyx
import app.onyx.camera.ui.theme.Motion

@Composable
fun SettingsScreen(vm: CameraViewModel, s: AppSettings, ui: UiState, onReplayIntro: () -> Unit = {}) {
    val c = LocalOnyx.current
    BackHandler { vm.show(Screen.CAMERA) }

    val lenses = ui.lenses
    var lensTab by remember { mutableIntStateOf(lenses.indexOfFirst { it.key == ui.lens?.key }.coerceAtLeast(0)) }
    val lens = lenses.getOrNull(lensTab)

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconChip(Icons.AutoMirrored.Outlined.ArrowBack, "Back to camera") { vm.show(Screen.CAMERA) }
            Spacer(Modifier.width(12.dp))
            Text("Settings", color = c.text, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        }

        Section("PHONE", 0) {
            val current = vm.profileOf(s)
            Segmented(
                options = PhoneProfile.entries.map { it.label.removePrefix("Galaxy ").replace("Other Android phone", "Other") },
                selected = current.ordinal,
                onSelect = { vm.setPhone(PhoneProfile.entries[it], finishOnboarding = true) },
            )
            Card(padded = true) {
                current.notes.forEachIndexed { i, note ->
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text("•", color = c.accent, fontSize = 13.sp, modifier = Modifier.width(14.dp))
                        Text(note, color = c.textDim, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                }
            }
            Text(
                "Replay the intro", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .springClick("Replay the intro", onClick = onReplayIntro)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
            )
        }

        Section("PHOTO FORMAT", 1) {
            Card {
                PhotoFormat.entries.forEachIndexed { i, f ->
                    Radio(f.label, f.hint, selected = s.format == f, divider = i < PhotoFormat.entries.size - 1) {
                        vm.updateSettings { it.copy(format = f) }
                    }
                }
            }
            if (lenses.any { !it.supportsRaw && !it.front }) {
                Note("Lenses marked \"JPEG only\" below don't give RAW to other apps on this phone. They save a JPEG instead.")
            }
        }

        Section("PROCESSING", 2) {
            if (lenses.isNotEmpty()) {
                Segmented(
                    options = lenses.map { it.title.replace(" Tele", "") },
                    selected = lensTab,
                    onSelect = { lensTab = it },
                )
            }
            if (lens != null) {
                val p = s.processingFor(lens.key)
                Card {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(lens.title, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(
                            buildString {
                                append(if (lens.supportsRaw) "RAW" else "JPEG only")
                                if (!lens.physical) append(" · zoom on main")
                            },
                            color = c.textFaint, fontSize = 12.sp,
                        )
                    }
                    Divider()
                    LevelRow("Noise reduction", p.noise) { l -> vm.updateProcessing(lens.key) { it.copy(noise = l) } }
                    Divider()
                    LevelRow("Edge sharpening", p.sharpen) { l -> vm.updateProcessing(lens.key) { it.copy(sharpen = l) } }
                    Divider()
                    Toggle("Hot pixel correction", "Hides stuck pixels; can soften fine detail", p.hotPixel) { v ->
                        vm.updateProcessing(lens.key) { it.copy(hotPixel = v) }
                    }
                    Divider()
                    Toggle("Lens distortion fix", "Straightens the ultrawide's curved edges", p.distortion) { v ->
                        vm.updateProcessing(lens.key) { it.copy(distortion = v) }
                    }
                    Divider()
                    Toggle("Colour fringe fix", "Removes purple edges on high contrast", p.aberration, divider = false) { v ->
                        vm.updateProcessing(lens.key) { it.copy(aberration = v) }
                    }
                }
            }
            Note(
                "Everything is off by default and applies only to the lens chosen above. " +
                    "Scene optimizer, multi-frame HDR and beauty filters belong to Samsung's own camera app; Onyx never turns them on. " +
                    "RAW files are never processed.",
            )
        }

        Section("APPEARANCE", 3) {
            Card(padded = true) {
                Segmented(ThemeMode.entries.map { it.label }, s.theme.ordinal, onSelect = { i ->
                    vm.updateSettings { it.copy(theme = ThemeMode.entries[i]) }
                })
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Accent", color = c.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Accent.entries.forEach { a ->
                            val on = a == s.accent
                            val ring by animateDpAsState(if (on) 3.dp else 0.dp, Motion.bouncy(), label = "ring")
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .springClick(a.label) { vm.updateSettings { it.copy(accent = a) } }
                                    .clip(CircleShape)
                                    .background(Color(if (c.isDark) a.dark else a.light))
                                    .border(ring, c.text, CircleShape),
                            )
                        }
                    }
                }
            }
        }

        Section("CONTROLS", 4) {
            Card {
                Toggle("Grid", "Rule-of-thirds lines", s.grid) { v -> vm.updateSettings { it.copy(grid = v) } }
                Divider()
                Toggle("Volume keys take photo", null, s.volumeShutter) { v -> vm.updateSettings { it.copy(volumeShutter = v) } }
                Divider()
                Toggle("Resume where you left off", "Reopen on your last mode and lens", s.resume, divider = false) { v ->
                    vm.updateSettings { it.copy(resume = v) }
                }
            }
            Note("Location is never saved into photos. Photos go to DCIM/Onyx.")
        }
        Text("Onyx 0.4 · early build", color = c.textFaint, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

/** A titled group that cascades in, each one a beat after the one above. */
@Composable
private fun Section(title: String, index: Int, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalOnyx.current
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(60L * index); enter.animateTo(1f, Motion.bouncy()) }
    Column(
        Modifier.graphicsLayer { alpha = enter.value.coerceIn(0f, 1f); translationY = (1f - enter.value) * 60f },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title, color = c.textFaint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        content()
    }
}

@Composable
private fun Card(padded: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalOnyx.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(c.surface)
            .padding(horizontal = 14.dp, vertical = if (padded) 14.dp else 4.dp),
        content = content,
    )
}

@Composable
private fun Divider() {
    val c = LocalOnyx.current
    Box(Modifier.fillMaxWidth().height(1.dp).background(c.line.copy(alpha = 0.6f)))
}

@Composable
private fun Note(text: String) {
    val c = LocalOnyx.current
    Text(text, color = c.textFaint, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 4.dp))
}

@Composable
private fun Radio(title: String, hint: String?, selected: Boolean, divider: Boolean, onClick: () -> Unit) {
    val c = LocalOnyx.current
    val ring by animateDpAsState(if (selected) 6.dp else 2.dp, Motion.bouncy(), label = "radio")
    val col by animateColorAsState(if (selected) c.accent else c.textFaint, Motion.snappy(), label = "radioCol")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clickable(remember { MutableInteractionSource() }, null, role = Role.RadioButton, onClick = onClick)
            .semantics { stateDescription = if (selected) "Selected" else "Not selected" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, color = c.text, fontSize = 14.sp)
            if (hint != null) Text(hint, color = c.textFaint, fontSize = 12.sp)
        }
        Box(Modifier.size(22.dp).clip(CircleShape).border(ring, col, CircleShape))
    }
    if (divider) Divider()
}

@Composable
private fun Toggle(title: String, hint: String?, on: Boolean, divider: Boolean = false, onChange: (Boolean) -> Unit) {
    val c = LocalOnyx.current
    val track by animateColorAsState(if (on) c.accent else c.line, Motion.snappy(), label = "track")
    val thumbX by animateDpAsState(if (on) 20.dp else 0.dp, Motion.bouncy(), label = "thumb")
    val thumb by animateColorAsState(if (on) c.bg else c.textFaint, Motion.snappy(), label = "thumbCol")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Switch) { onChange(!on) }
            .semantics { contentDescription = title; stateDescription = if (on) "On" else "Off" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, color = c.text, fontSize = 14.sp)
            if (hint != null) Text(hint, color = c.textFaint, fontSize = 12.sp)
        }
        Box(
            Modifier
                .size(width = 44.dp, height = 24.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(track)
                .padding(2.dp),
        ) {
            Box(Modifier.offset(x = thumbX).size(20.dp).clip(CircleShape).background(thumb))
        }
    }
    if (divider) Divider()
}

@Composable
private fun LevelRow(title: String, level: Level, onChange: (Level) -> Unit) {
    val c = LocalOnyx.current
    Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = c.text, fontSize = 14.sp)
        Segmented(Level.entries.map { it.label }, level.ordinal, height = 34.dp, onSelect = { onChange(Level.entries[it]) })
    }
}
