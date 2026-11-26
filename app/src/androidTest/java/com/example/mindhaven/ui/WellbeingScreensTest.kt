package com.example.mindhaven.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.mindhaven.data.wellbeing.ContentItem
import com.example.mindhaven.ui.theme.screens.LibraryItems
import com.example.mindhaven.ui.theme.screens.FeedbackForm
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WellbeingScreensTest {
    @get:Rule val compose=createComposeRule()
    @Test fun libraryOpensSelectedCatalogItem() {
        var selected: String?=null
        compose.setContent { MaterialTheme { Column { LibraryItems(listOf(ContentItem("id","Quiet moment","Rest","meditation",null,30,true))) { selected=it.id } } } }
        compose.onNodeWithText("Quiet moment").performClick();compose.runOnIdle {assertEquals("id",selected)}
    }
    @Test fun feedbackSendsSkipWithOptionalScores() {
        var value: String?=null;var score: Int?=null
        compose.setContent { MaterialTheme { Column { FeedbackForm(true) { v,b,_ -> value=v;score=b } } } }
        compose.onNodeWithText("Before mood (optional)").performTextInput("6")
        compose.onNodeWithText("Skip").performClick();compose.runOnIdle {assertEquals("skipped",value);assertEquals(6,score)}
    }
    @Test fun feedbackRejectsInvalidMoodScores() {
        compose.setContent { MaterialTheme { Column { FeedbackForm(true) { _,_,_ -> fail("Invalid score must not submit") } } } }
        compose.onNodeWithText("After mood (optional)").performTextInput("11")
        compose.onNodeWithText("Better").assertIsNotEnabled()
    }
}
