package com.spaceboy.ridebuddy

import android.view.View
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.accessibility.AccessibilityChecks
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.spaceboy.ridebuddy.data.AppSettings
import com.spaceboy.ridebuddy.data.AppSettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.hamcrest.Matcher
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule

class MainActivityAccessibilityTest {
    private val appSettingsIsolation = AppSettingsIsolationRule()
    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(appSettingsIsolation).around(composeRule)

    @Test
    fun majorScreensPassAccessibilityChecks() {
        composeRule.onNodeWithText("Skip").assertIsDisplayed()
        runAccessibilityScan()
        composeRule.onNodeWithText("Skip").performClick()
        composeRule.waitForIdle()

        listOf("Live", "Insights", "History", "Settings").forEach { destination ->
            composeRule.onNodeWithTag("top-level-$destination").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("top-level-$destination").assertIsDisplayed()
            runAccessibilityScan()
        }

        composeRule.onNodeWithText("Google Navigation key").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Google Navigation API key").assertIsDisplayed()
        runAccessibilityScan()

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.onNodeWithText("Connection details").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Share connection report").assertIsDisplayed()
        runAccessibilityScan()
    }

    private fun runAccessibilityScan() {
        onView(isRoot()).perform(
            object : ViewAction {
                override fun getConstraints(): Matcher<View> = isRoot()

                override fun getDescription(): String = "Run accessibility checks from the root view"

                override fun perform(uiController: UiController, view: View) {
                    uiController.loopMainThreadUntilIdle()
                }
            },
        )
    }

    companion object {
        @JvmStatic
        @BeforeClass
        fun enableAccessibilityChecks() {
            AccessibilityChecks.enable().setRunChecksFromRootView(true)
        }
    }
}

private class AppSettingsIsolationRule : ExternalResource() {
    private lateinit var repository: AppSettingsRepository
    private lateinit var originalSettings: AppSettings

    override fun before() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        repository = context.appContainer.appSettings
        runBlocking {
            originalSettings = repository.awaitLoaded()
            repository.update { settings -> settings.copy(onboardingComplete = false) }
            repository.settings.first { !it.onboardingComplete }
        }
    }

    override fun after() {
        runBlocking {
            repository.update { originalSettings }
            repository.settings.first { it == originalSettings }
        }
    }
}
