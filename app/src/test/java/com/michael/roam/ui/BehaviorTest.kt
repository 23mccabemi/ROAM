package com.michael.roam.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.michael.roam.model.CrewSos
import com.michael.roam.model.GROUP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The things that would hurt most if they broke: SOS, what counts as read, and drafts. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class BehaviorTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before fun granted() {
        shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun start(api: FakeRoam, link: String? = null) = rule.setContent { RoamRoot(api, FakeSlots, link, {}, { _, _ -> }) }

    @Test fun shortPressOnSosExplainsAndSendsNothing() {
        val api = FakeRoam.hikers()
        start(api)
        rule.onNodeWithContentDescription("SOS").performTouchInput { down(center); advanceEventTime(100); up() }
        rule.onNodeWithText("Send an SOS").assertIsDisplayed()
        assertFalse("startSos" in api.calls)
    }

    @Test fun fullHoldSendsSos() {
        val api = FakeRoam.hikers()
        start(api)
        rule.waitForIdle()
        // Otherwise the test clock runs through the whole hold by itself.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("SOS").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(1000)
        assertFalse("startSos" in api.calls)
        rule.mainClock.advanceTimeBy(1000)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(1, api.calls.count { it == "startSos" })
        rule.onNodeWithText("Your SOS is on").assertIsDisplayed()
    }

    @Test fun messagesUnderAnSosAreNotRead() {
        val api = FakeRoam.hikers()
        api.crewSos.value = listOf(CrewSos(FakeRoam.ANA, "Ana Whitfield", 0, 0, null))
        start(api, "thread:$GROUP")
        rule.waitForIdle()
        assertFalse(api.calls.any { it.startsWith("markRead") })
        rule.onNodeWithText("Silence").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertTrue("markRead $GROUP" in api.calls)
    }

    @Test fun homeAloneReadsNothing() {
        val api = FakeRoam.hikers()
        start(api)
        rule.waitForIdle()
        assertFalse(api.calls.any { it.startsWith("markRead") })
    }

    @Test fun draftsOutliveTheScreen() {
        val api = FakeRoam.hikers()
        start(api, "thread:$GROUP")
        rule.onNodeWithText("Message the group").performTextInput("Half a thought")
        rule.waitForIdle()
        assertEquals("Half a thought", UiStore(app).draft(GROUP))
        rule.onNodeWithContentDescription("Send").performClick()
        assertTrue("send $GROUP Half a thought" in api.calls)
        assertEquals("", UiStore(app).draft(GROUP))
    }

    @Test fun firstRunGoesNameGroupRadioMap() {
        val api = FakeRoam.newUser()
        start(api)
        rule.onNodeWithText("Name").performTextInput("Michael")
        rule.onNodeWithText("Continue").performClick()
        rule.onNodeWithText("Start a new group").performClick()
        rule.onNodeWithText("Group name").performTextInput("Hikers")
        rule.onNodeWithText("Start group").performClick()
        rule.onNodeWithText("Set up later").performClick()
        rule.onNodeWithText("No radio connected").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Set up later").fetchSemanticsNodes().size)
    }
}
