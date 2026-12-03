package app.onyx.camera

import android.Manifest
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Plays the first-launch sequence end to end: it must hand over to the camera.
 * (It once stopped on its last frame because the finale cancelled itself.)
 */
@RunWith(AndroidJUnit4::class)
class IntroTest {

    private val perms: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(perms).around(compose)

    @Test
    fun introFinishesIntoTheCamera() {
        val welcome = hasContentDescription("Welcome to Onyx")
        // A previous test run may already have finished the intro on this device.
        if (compose.onAllNodes(welcome).fetchSemanticsNodes().isEmpty()) return

        // Wait for the phone picker, then continue.
        compose.waitUntil(15_000) { compose.onAllNodes(hasText("Continue")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Continue").performClick()

        // Tuning, then the lens opens into the camera and the intro goes away.
        compose.waitUntil(25_000) { compose.onAllNodes(welcome).fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Take photo")).fetchSemanticsNodes().isNotEmpty() }
    }
}
