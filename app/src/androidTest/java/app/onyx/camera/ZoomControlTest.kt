package app.onyx.camera

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.onyx.camera.data.Accent
import app.onyx.camera.data.ThemeMode
import app.onyx.camera.ui.components.ZoomControl
import app.onyx.camera.ui.theme.OnyxTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The zoom control on its own, driven like a finger would. */
@RunWith(AndroidJUnit4::class)
class ZoomControlTest {

    @get:Rule
    val compose = createComposeRule()

    private val stops = listOf(0.6f, 1f, 3f, 10f)
    private var zoom by mutableFloatStateOf(1f)
    private var selected by mutableIntStateOf(-1)
    private var calls = 0

    private fun show(start: Float = 1f) {
        zoom = start
        compose.setContent {
            OnyxTheme(ThemeMode.DARK, Accent.WHITE) {
                ZoomControl(
                    zoom = zoom, stops = stops, min = 0.6f, max = 30f,
                    onZoom = { zoom = it; calls++ },
                    onSelectStop = { selected = it },
                )
            }
        }
    }

    @Test
    fun tappingALensSelectsIt() {
        show()
        compose.onNodeWithTag("lens_2").performClick()
        assertEquals(2, selected)
        compose.onNodeWithTag("lens_0").performClick()
        assertEquals(0, selected)
    }

    @Test
    fun lensButtonsAreBigEnoughToHit() {
        show()
        for (i in stops.indices) {
            compose.onNodeWithTag("lens_$i").assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)
        }
    }

    @Test
    fun draggingLeftZoomsIn_rightZoomsOut() {
        show(2f)
        compose.onNodeWithTag("zoom").performTouchInput { swipeLeft(startX = centerX + width * 0.3f, endX = centerX - width * 0.3f, durationMillis = 900) }
        compose.waitForIdle()
        val zoomedIn = zoom
        assertTrue("expected more than 2x, got $zoomedIn", zoomedIn > 2.05f)
        compose.onNodeWithTag("zoom").performTouchInput { swipeRight(startX = centerX - width * 0.3f, endX = centerX + width * 0.3f, durationMillis = 900) }
        compose.waitForIdle()
        assertTrue("expected less than $zoomedIn, got $zoom", zoom < zoomedIn)
    }

    @Test
    fun dragOpensTheRuler_whichFoldsBackWhenLeftAlone() {
        show()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("zoom").performTouchInput { swipeLeft(startX = centerX + width * 0.25f, endX = centerX - width * 0.25f, durationMillis = 600) }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithTag("zoom_ruler").assertExists()
        compose.mainClock.advanceTimeBy(2500)
        compose.onNodeWithTag("zoom_ruler").assertDoesNotExist()
        compose.onNodeWithTag("lens_1").assertExists()
    }

    @Test
    fun hugeSwipesStayWithinTheRange() {
        show()
        repeat(4) { compose.onNodeWithTag("zoom").performTouchInput { swipeLeft(durationMillis = 300) } }
        compose.waitForIdle()
        assertTrue("zoom $zoom above max", zoom <= 30f + 1e-3f)
        repeat(4) { compose.onNodeWithTag("zoom").performTouchInput { swipeRight(durationMillis = 300) } }
        compose.waitForIdle()
        assertTrue("zoom $zoom below min", zoom >= 0.6f - 1e-3f)
    }

    @Test
    fun releasingNearALensSnapsOntoIt() {
        show(2.8f)
        // A slow, short drag (no flick) toward 3x. In dp so it means the same on any screen:
        // ~16 dp of ruler after the touch slop lands on 3x; the snap window is about ±9 dp.
        compose.onNodeWithTag("zoom").performTouchInput {
            val half = 24.dp.toPx() / 2
            swipeLeft(startX = centerX + half, endX = centerX - half, durationMillis = 1200)
        }
        compose.waitForIdle()
        assertEquals(3f, zoom, 1e-3f)
    }

    @Test
    fun aFlickKeepsGoing() {
        show(1f)
        compose.onNodeWithTag("zoom").performTouchInput { swipeLeft(startX = centerX + 40.dp.toPx(), endX = centerX - 40.dp.toPx(), durationMillis = 40) }
        compose.waitForIdle()
        // 80 px is only ~a tenth of the ruler; momentum should carry well past that.
        val dragOnly = app.onyx.camera.camera.ZoomMath.zoomAt(app.onyx.camera.camera.ZoomMath.position(1f, 0.6f, 30f) + 80f / 900f, 0.6f, 30f)
        assertTrue("flick reached $zoom, drag alone ~$dragOnly", zoom > dragOnly)
    }

    @Test
    fun accessibilityCanSetZoomDirectly() {
        show()
        compose.onNodeWithTag("zoom").performSemanticsAction(SemanticsActions.SetProgress) { it(5f) }
        assertEquals(5f, zoom, 1e-3f)
    }

    @Test
    fun activeButtonShowsTheExactZoom() {
        show(2.4f)
        compose.onNodeWithTag("lens_1").assertExists()
        compose.onNode(androidx.compose.ui.test.hasText("2.4Ã—")).assertExists()
    }
}
