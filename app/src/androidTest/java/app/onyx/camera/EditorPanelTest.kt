package app.onyx.camera

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.onyx.camera.data.Accent
import app.onyx.camera.data.ThemeMode
import app.onyx.camera.editor.EditorScreen
import app.onyx.camera.editor.EditorState
import app.onyx.camera.editor.EditorViewModel
import app.onyx.camera.ui.theme.OnyxTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The editor's tool panel: swipe it down to hide, up to bring it back; tapping still works. */
@RunWith(AndroidJUnit4::class)
class EditorPanelTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show() {
        val vm = EditorViewModel(ApplicationProvider.getApplicationContext<Application>())
        compose.setContent {
            OnyxTheme(ThemeMode.DARK, Accent.WHITE) { EditorScreen(vm, EditorState(), onClose = {}) }
        }
        compose.onNodeWithTag("panel_body").assertExists()
    }

    @Test
    fun swipeDownHides_swipeUpShows() {
        show()
        compose.onNodeWithTag("panel_handle").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 140.dp.toPx(), durationMillis = 300)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("panel_body").assertDoesNotExist()

        compose.onNodeWithTag("panel_handle").performTouchInput {
            swipeUp(startY = centerY, endY = centerY - 80.dp.toPx(), durationMillis = 300)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("panel_body").assertExists()
    }

    @Test
    fun aSmallNudgeSpringsBack() {
        show()
        compose.onNodeWithTag("panel_handle").performTouchInput {
            // Slow and short: below the 56 dp threshold, no flick.
            swipeDown(startY = centerY, endY = centerY + 30.dp.toPx(), durationMillis = 900)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("panel_body").assertExists()
    }

    @Test
    fun aQuickFlickDownHides() {
        show()
        compose.onNodeWithTag("panel_handle").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 40.dp.toPx(), durationMillis = 40)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("panel_body").assertDoesNotExist()
    }

    @Test
    fun tappingTheHandleStillToggles() {
        show()
        compose.onNodeWithTag("panel_handle").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("panel_body").assertDoesNotExist()
        compose.onNodeWithTag("panel_handle").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("panel_body").assertExists()
    }
}
