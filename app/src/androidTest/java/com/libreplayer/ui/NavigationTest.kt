package com.libreplayer.ui

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToLog
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.libreplayer.R
import com.libreplayer.app.MainActivity
import com.libreplayer.util.audioReadPermission
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationTest {
    @get:Rule(order = 0)
    val permission: GrantPermissionRule = GrantPermissionRule.grant(audioReadPermission())

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun fourAccessibleTabsRemainReachableAndRadioExplainsNetworkUse() {
        val tabs = listOf(R.string.plus_search, R.string.plus_radio,
            R.string.plus_podcasts, R.string.plus_library)
        tabs.forEach { tab ->
            bottomItem(tab).assertIsDisplayed().assertHasClickAction()
            if (tab == R.string.plus_library) bottomItem(tab).assertIsSelected()
            else bottomItem(tab).assertIsNotSelected()
        }
        tabs.forEach { selected ->
            bottomItem(selected).performClick().assertIsSelected()
            tabs.filter { it != selected }.forEach { bottomItem(it).assertIsNotSelected() }
            if (selected == R.string.plus_radio) {
                compose.onNodeWithText(compose.activity.getString(R.string.radio_privacy)).assertIsDisplayed()
            }
        }
    }

    @Test
    fun librarySectionSurvivesSearchAndRadioTabs() {
        var stage = "initial Library"
        try {
            bottomItem(R.string.plus_library).assertIsSelected()
            stage = "select Alben"
            selectedItem(compose.activity.getString(R.string.plus_albums)).performScrollTo().performClick().assertIsSelected()
            stage = "open Search"
            bottomItem(R.string.plus_search).performClick().assertIsSelected()
            stage = "Library restored after Search"
            bottomItem(R.string.plus_library).performClick().assertIsSelected()
            selectedItem(compose.activity.getString(R.string.plus_albums)).assertIsSelected()
            stage = "open Radio"
            bottomItem(R.string.plus_radio).performClick().assertIsSelected()
            stage = "Library restored after Radio"
            bottomItem(R.string.plus_library).performClick().assertIsSelected()
            selectedItem(compose.activity.getString(R.string.plus_albums)).assertIsSelected()
        } catch (failure: Throwable) {
            Log.e("NavigationTest", "Navigation failure at: $stage", failure)
            runCatching { compose.onRoot(useUnmergedTree = true).printToLog("NavigationTest") }
                .onFailure { Log.e("NavigationTest", "Could not dump semantics", it) }
            runCatching {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    val file = File(
                        instrumentation.targetContext.getExternalFilesDir(null),
                        "navigation-library-restoration-failure.png",
                    )
                    file.outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    Log.e("NavigationTest", "Failure screenshot: ${file.absolutePath}")
                } finally {
                    screenshot.recycle()
                }
            }.onFailure { Log.e("NavigationTest", "Could not capture screenshot", it) }
            throw failure
        }
    }

    @Test
    fun settingsOffersVisibleReturnToLibrary() {
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.plus_settings)).performScrollTo().performClick()
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.plus_back)).assertIsDisplayed().performClick()
        bottomItem(R.string.plus_library).assertIsSelected()
    }

    private fun bottomItem(label: Int) = compose.onNode(
        hasContentDescription(compose.activity.getString(label)) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected),
    )

    private fun selectedItem(text: String) = compose.onNode(
        hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected),
    )
}
