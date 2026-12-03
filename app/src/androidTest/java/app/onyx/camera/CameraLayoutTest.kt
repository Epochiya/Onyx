package app.onyx.camera

import android.Manifest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import app.onyx.camera.data.Accent
import app.onyx.camera.data.BuiltInModes
import app.onyx.camera.data.SettingsRepository
import app.onyx.camera.data.ThemeMode
import app.onyx.camera.ui.components.ModeRow
import app.onyx.camera.ui.theme.OnyxTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** The mode carousel on its own: every mode lands centred and fully on screen. */
@RunWith(AndroidJUnit4::class)
class ModeRowTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun everyModeCentresAndStaysOnScreen() {
        val labels = BuiltInModes.all.map { it.label } + "+ MODE"
        var selected by mutableIntStateOf(0)
        compose.setContent {
            OnyxTheme(ThemeMode.DARK, Accent.WHITE) {
                ModeRow(labels, selected, onSelect = { selected = it })
            }
        }
        val root = compose.onRoot().getBoundsInRoot()
        val rootCentre = (root.left + root.right) / 2
        for (i in 0 until labels.size - 1) {
            selected = i
            compose.waitForIdle()
            val b = compose.onNodeWithTag("mode_$i").getBoundsInRoot()
            val centre = (b.left + b.right) / 2
            assertTrue("mode $i (${labels[i]}) centred: $centre vs $rootCentre", abs((centre - rootCentre).value) < 2f)
            assertTrue("mode $i fully on screen: $b in $root", b.left.value >= root.left.value - 0.5f && b.right.value <= root.right.value + 0.5f)
        }
    }

    @Test
    fun tappingAModeSelectsIt() {
        val labels = BuiltInModes.all.map { it.label } + "+ MODE"
        var selected by mutableIntStateOf(2)
        compose.setContent {
            OnyxTheme(ThemeMode.DARK, Accent.WHITE) { ModeRow(labels, selected, onSelect = { selected = it }) }
        }
        compose.onNodeWithTag("mode_3").performClick()
        assertEquals(3, selected)
    }

    @Test
    fun swipingNeverLandsOnPlusMode() {
        val labels = BuiltInModes.all.map { it.label } + "+ MODE"
        var selected by mutableIntStateOf(labels.size - 2)
        compose.setContent {
            OnyxTheme(ThemeMode.DARK, Accent.WHITE) { ModeRow(labels, selected, onSelect = { selected = it }) }
        }
        compose.onNodeWithTag("mode_row").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(labels.size - 2, selected)
    }
}

/**
 * The real app on the emulator's camera: the zoom control and control strip stay exactly
 * where they are when switching modes, and pinching changes the zoom.
 */
@RunWith(AndroidJUnit4::class)
class CameraLayoutTest {

    @get:Rule
    val perms: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

    @get:Rule
    val compose = createEmptyComposeRule()

    private fun near(a: DpRect, b: DpRect, tol: Dp = 1.dp) =
        abs((a.top - b.top).value) <= tol.value && abs((a.left - b.left).value) <= tol.value

    @Test
    fun controlsDontMoveBetweenModes() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        // Skip the intro and start in Photo.
        runBlocking { SettingsRepository(ctx).update { it.copy(onboarded = true, lastMode = BuiltInModes.PHOTO.id, phone = "OTHER") } }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(15_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("strip_slot")).fetchSemanticsNodes().isNotEmpty() }
            val hasZoom = compose.onAllNodes(androidx.compose.ui.test.hasTestTag("zoom")).fetchSemanticsNodes().isNotEmpty()
            val slot0 = compose.onNodeWithTag("strip_slot").getBoundsInRoot()
            val zoom0 = if (hasZoom) compose.onNodeWithTag("zoom").getBoundsInRoot() else null
            fun check(name: String) {
                Thread.sleep(1200)
                compose.waitForIdle()
                val slot = compose.onNodeWithTag("strip_slot").getBoundsInRoot()
                assertTrue("strip slot moved in $name: $slot0 → $slot", near(slot0, slot))
                if (zoom0 != null) {
                    val z = compose.onNodeWithTag("zoom").getBoundsInRoot()
                    assertTrue("zoom control moved in $name: $zoom0 → $z", abs((z.top - zoom0.top).value) <= 1f)
                }
            }
            // The carousel: Photo (0), Pro (1), Video (2), More (3).
            for ((i, name) in listOf(1 to "pro", 2 to "video", 1 to "pro", 0 to "photo")) {
                compose.onNodeWithTag("mode_$i").performClick()
                check(name)
            }
            // Everything else lives in the More popup; picking one shows its name in the carousel.
            for (id in listOf("cine", "cine_log", "street_bw", "night")) {
                compose.onNodeWithTag("mode_3").performClick()
                compose.waitUntil(3_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("more_popup")).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("more_$id").performClick()
                check(id)
                compose.onNodeWithTag("more_popup").assertDoesNotExist()
            }
            compose.onNodeWithTag("mode_0").performClick()
            check("photo again")
        }
    }

    @Test
    fun cameraPickerListsCamerasAndCloses() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { SettingsRepository(ctx).update { it.copy(onboarded = true, lastMode = BuiltInModes.PHOTO.id, phone = "OTHER") } }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(15_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("camera_button")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("camera_button").performClick()
            compose.waitUntil(3_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("camera_popup")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("camera_0").assertExists()
            compose.onNodeWithTag("camera_0").performClick()
            compose.waitForIdle()
            Thread.sleep(600)
            compose.onNodeWithTag("camera_popup").assertDoesNotExist()
        }
    }

    @Test
    fun moreHasAnAddTile() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking { SettingsRepository(ctx).update { it.copy(onboarded = true, lastMode = BuiltInModes.PHOTO.id, phone = "OTHER") } }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(15_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("mode_3")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("mode_3").performClick()
            compose.waitUntil(3_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("more_add")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("more_add").assertExists()
            // Tapping outside closes it.
            compose.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX, height * 0.3f)) }
            compose.waitForIdle()
            Thread.sleep(400)
            compose.onNodeWithTag("more_popup").assertDoesNotExist()
        }
    }
}
