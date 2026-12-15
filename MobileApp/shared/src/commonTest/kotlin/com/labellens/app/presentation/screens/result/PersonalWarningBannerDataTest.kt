package com.labellens.app.presentation.screens.result

import com.labellens.app.domain.model.FitHeaderInfo
import com.labellens.app.domain.model.ProfileFitState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonalWarningBannerDataTest {

    @Test
    fun testA5BannerDataListsAllMatchedAllergensWhenTwoOrMorePresent() {
        val header = FitHeaderInfo(
            state = ProfileFitState.CONTAINS_YOURS,
            title = "Contains your allergen",
            subtitle = "Matches your profile",
            matchedTerms = listOf("Milk (Whole Milk Powder)", "Soy (Soy Lecithin)", "Peanut (Peanuts)"),
        )
        val banner = buildPersonalWarningBannerData(header)

        assertNotNull(banner)
        assertEquals(ProfileFitState.CONTAINS_YOURS, banner.fitState)
        assertEquals(3, banner.matchedTerms.size)
        assertTrue(banner.formattedMatchedTerms.contains("Milk (Whole Milk Powder)"))
        assertTrue(banner.formattedMatchedTerms.contains("Soy (Soy Lecithin)"))
        assertTrue(banner.formattedMatchedTerms.contains("Peanut (Peanuts)"))
        assertEquals(
            "Milk (Whole Milk Powder), Soy (Soy Lecithin), Peanut (Peanuts)",
            banner.formattedMatchedTerms,
        )
    }

    @Test
    fun testA5BannerDataShowsNotEnoughInfoAndUncertaintyNotes() {
        val header = FitHeaderInfo(
            state = ProfileFitState.NOT_ENOUGH_INFO,
            title = "Not enough info",
            subtitle = "Ingredients cut off",
            isCutOff = true,
        )
        val notes = listOf("Label text appears short or incomplete.")
        val banner = buildPersonalWarningBannerData(header, notes)

        assertNotNull(banner)
        assertEquals(ProfileFitState.NOT_ENOUGH_INFO, banner.fitState)
        assertEquals(notes, banner.uncertaintyNotes)
        assertEquals("Label text appears short or incomplete.", banner.formattedUncertaintyNotes)
    }

    @Test
    fun testA5BannerDataRendersUncertaintyNotesEvenWithoutCutOffState() {
        val header = FitHeaderInfo(
            state = ProfileFitState.NO_MATCHES,
            title = "No matches",
            subtitle = "Clean",
        )
        val bannerWithNotes = buildPersonalWarningBannerData(
            fitHeader = header,
            uncertaintyNotes = listOf("Could not find standard matches for parsed ingredients: XYZ."),
        )
        assertNotNull(bannerWithNotes)
        assertEquals(ProfileFitState.NOT_ENOUGH_INFO, bannerWithNotes.fitState)
        assertTrue(bannerWithNotes.formattedUncertaintyNotes.contains("XYZ"))

        // No warning banner when clean NO_MATCHES and zero uncertainty notes
        val cleanBanner = buildPersonalWarningBannerData(
            fitHeader = header,
            uncertaintyNotes = emptyList(),
        )
        assertNull(cleanBanner)
    }
}
