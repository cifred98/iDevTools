package dev.idev.studio

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class StoreNavigationTest {
    @get:Rule val ui = createAndroidComposeRule<Editor>()

    @Test fun appStoreOpensDownloadsAndKeepsListingLinksAccessible() {
        ui.onNodeWithText("App Store").performScrollTo().performClick()
        ui.onNodeWithText("Encrypted IPAs").assertHasClickAction()
        ui.onNodeWithText("Download encrypted IPAs").assertIsDisplayed()
        ui.onNodeWithText("Sign in with the Apple Account", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Listing links").performClick()
        ui.onNodeWithText("Browse Apple’s iPhone catalog").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Encrypted IPAs").performClick()
        ui.onNodeWithText("Download encrypted IPAs").assertIsDisplayed()
    }
}
