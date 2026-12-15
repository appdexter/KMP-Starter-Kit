package com.labellens.app.domain.analyzer

import com.labellens.app.domain.model.Allergen
import com.labellens.app.domain.model.AllergenCategory
import com.labellens.app.domain.model.AppLanguage
import com.labellens.app.domain.model.AttentionFlag
import com.labellens.app.domain.model.AvoidPreference
import com.labellens.app.domain.model.DietaryGoal
import com.labellens.app.domain.model.Market
import com.labellens.app.domain.model.NutritionFact
import com.labellens.app.domain.model.PortionInfo
import com.labellens.app.domain.model.PortionMode
import com.labellens.app.domain.model.ProfileFitState
import com.labellens.app.domain.model.UserProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuditFix1SafetyTest {

    private val analyzer = LabelAnalyzer()

    // =========================================================================
    // A1: Composite token splitting before false-positive whitelist / matching
    // =========================================================================

    @Test
    fun testA1MilkChocolateParentheticalWithCocoaButterStillTriggersMilk() {
        val token = "Milk Chocolate (Sugar, Cocoa Butter, Whole Milk Powder)"
        assertNotNull(
            ProfileFitEvaluator.matchAllergenCategory(token, AllergenCategory.MILK),
            "Cocoa Butter inside Milk Chocolate parenthetical must NOT suppress milk detection",
        )

        val label = "INGREDIENTS: $token, Vanilla Extract, Salt."
        val profile = UserProfile(allergies = setOf(Allergen.MILK))
        val result = analyzer.analyze("Chocolate Bar", label, profile, language = AppLanguage.ENGLISH)

        assertEquals(ProfileFitState.CONTAINS_YOURS, result.fitHeader?.state)
        assertTrue(result.watchOutForYou.any { it.title.contains("Milk", ignoreCase = true) })
    }

    @Test
    fun testA1DarkCoatingWithCocoaButterAndWholeMilkPowderTriggersMilk() {
        val token = "Dark Coating (Sugar, Cocoa Butter, Whole Milk Powder)"
        assertNotNull(
            ProfileFitEvaluator.matchAllergenCategory(token, AllergenCategory.MILK),
            "Cocoa Butter sibling must NOT suppress Whole Milk Powder inside parenthetical",
        )

        val label = "INGREDIENTS: Oats, $token, Sea Salt."
        val profile = UserProfile(allergies = setOf(Allergen.MILK))
        val result = analyzer.analyze("Coated Bar", label, profile, language = AppLanguage.ENGLISH)

        assertEquals(ProfileFitState.CONTAINS_YOURS, result.fitHeader?.state)
        assertTrue(result.watchOutForYou.any { it.title.contains("Milk", ignoreCase = true) })
    }

    @Test
    fun testA1PureCocoaButterParentheticalStillWhitelisted() {
        val token = "Dark Chocolate (Cocoa Mass, Sugar, Cocoa Butter, Vanilla)"
        assertNull(
            ProfileFitEvaluator.matchAllergenCategory(token, AllergenCategory.MILK),
            "Dark Chocolate containing only Cocoa Butter must remain whitelisted for Milk",
        )

        val label = "INGREDIENTS: $token, Sea Salt."
        val profile = UserProfile(allergies = setOf(Allergen.MILK))
        val result = analyzer.analyze("Vegan Dark Chocolate", label, profile, language = AppLanguage.ENGLISH)

        assertFalse(result.fitHeader?.state == ProfileFitState.CONTAINS_YOURS)
        assertTrue(result.watchOutForYou.none { it.title.contains("Milk", ignoreCase = true) })
    }

    // =========================================================================
    // A2: Colon-less CONTAINS declarations + fitHeader agreement + minor % clause
    // =========================================================================

    @Test
    fun testA2ColonLessContainsRaisesBothFitHeaderAndWatchOut() {
        val label = """
            INGREDIENTS: Sugar, Palm Oil, Corn Starch, Natural Vanilla.
            CONTAINS MILK, SOY.
        """.trimIndent()
        val profile = UserProfile(allergies = setOf(Allergen.MILK, Allergen.SOY))
        val result = analyzer.analyze("Wafer Snack", label, profile, language = AppLanguage.ENGLISH)

        assertEquals(ProfileFitState.CONTAINS_YOURS, result.fitHeader?.state)
        val matchedTerms = result.fitHeader?.matchedTerms.orEmpty()
        assertTrue(matchedTerms.any { it.contains("Milk", ignoreCase = true) }, "fitHeader must include Milk: $matchedTerms")
        assertTrue(matchedTerms.any { it.contains("Soy", ignoreCase = true) }, "fitHeader must include Soy: $matchedTerms")
        assertTrue(result.watchOutForYou.any { it.title.contains("Milk", ignoreCase = true) })
        assertTrue(result.watchOutForYou.any { it.title.contains("Soy", ignoreCase = true) })
    }

    @Test
    fun testA2VietnameseColonLessChuaRaisesFitHeaderAndWatchOut() {
        val label = """
            THÀNH PHẦN: Đường, Dầu thực vật, Tinh bột bắp.
            CHỨA SỮA, ĐẬU NÀNH.
        """.trimIndent()
        val profile = UserProfile(allergies = setOf(Allergen.MILK, Allergen.SOY))
        val result = analyzer.analyze("Bánh xốp", label, profile, language = AppLanguage.VIETNAMESE)

        assertEquals(ProfileFitState.CONTAINS_YOURS, result.fitHeader?.state)
        assertTrue(result.watchOutForYou.any { it.relatedIngredient != null })
        assertEquals(2, result.watchOutForYou.size)
    }

    @Test
    fun testA2ContainsOnePercentOrLessStillYieldsWheyAndSoyLecithin() {
        val labelWithHeader = """
            INGREDIENTS: Enriched Corn Meal, Vegetable Oil, Salt.
            Contains 1% or less of: Whey, Soy Lecithin.
        """.trimIndent()
        val profile = UserProfile(allergies = setOf(Allergen.MILK, Allergen.SOY))
        val result = analyzer.analyze("Corn Chips", labelWithHeader, profile, language = AppLanguage.ENGLISH)

        assertEquals(ProfileFitState.CONTAINS_YOURS, result.fitHeader?.state)
        assertTrue(result.watchOutForYou.any { it.title.contains("Milk", ignoreCase = true) })
        assertTrue(result.watchOutForYou.any { it.title.contains("Soy", ignoreCase = true) })
        assertTrue(result.fullBreakdown.any { it.rawName.contains("Whey", ignoreCase = true) })
        assertTrue(result.fullBreakdown.any { it.rawName.contains("Soy Lecithin", ignoreCase = true) })

        // Also test standalone clause without an Ingredients header
        val standalone = "Contains 1% or less of: Whey, Soy Lecithin"
        val standaloneResult = analyzer.analyze("Snippet", standalone, profile, language = AppLanguage.ENGLISH)
        assertEquals(ProfileFitState.CONTAINS_YOURS, standaloneResult.fitHeader?.state)
        assertTrue(standaloneResult.watchOutForYou.any { it.title.contains("Milk", ignoreCase = true) })
        assertTrue(standaloneResult.watchOutForYou.any { it.title.contains("Soy", ignoreCase = true) })
    }

    @Test
    fun testA2ContainsLessThanTwoPercentNonAllergenDoesNotFalseTrigger() {
        val label = "INGREDIENTS: Rolled Oats, Sugar, Contains less than 2% of: Sea Salt, Cinnamon."
        val profile = UserProfile(allergies = setOf(Allergen.MILK, Allergen.SOY))
        val result = analyzer.analyze("Spiced Oats", label, profile, language = AppLanguage.ENGLISH)

        assertEquals(ProfileFitState.NO_MATCHES, result.fitHeader?.state)
        assertTrue(result.watchOutForYou.isEmpty())
    }

    @Test
    fun testA2ContainsNoMilkNegationDoesNotFalseTrigger() {
        val label = "INGREDIENTS: Water, Oats, Sea Salt. Contains no milk."
        val profile = UserProfile(allergies = setOf(Allergen.MILK))
        val result = analyzer.analyze("Oat Drink", label, profile, language = AppLanguage.ENGLISH)

        assertFalse(result.fitHeader?.state == ProfileFitState.CONTAINS_YOURS)
        assertTrue(result.watchOutForYou.isEmpty())
    }

    // =========================================================================
    // A3: User allergy ALWAYS evaluated regardless of market pack
    // =========================================================================

    @Test
    fun testA3UserAllergyOutsideUSMarketPackStillEvaluated() {
        // Celery & Mustard are NOT in US MarketPack (9 categories), only EU_UK
        val label = "INGREDIENTS: Water, Tomatoes, Celery Seed, Dijon Mustard, Salt."
        val profile = UserProfile(
            allergies = setOf(Allergen.CELERY, Allergen.MUSTARD),
            selectedMarket = Market.US,
            importedFoodMode = false,
        )
        val result = analyzer.analyze("Savory Sauce", label, profile, language = AppLanguage.ENGLISH)

        assertEquals(ProfileFitState.CONTAINS_YOURS, result.fitHeader?.state)
        assertTrue(result.watchOutForYou.any { it.title.contains("Celery", ignoreCase = true) })
        assertTrue(result.watchOutForYou.any { it.title.contains("Mustard", ignoreCase = true) })
    }

    @Test
    fun testA3UserAllergyEvaluatedUnderPlaceholderJPAndKRMarkets() {
        val label = "INGREDIENTS: Wheat Flour, Whole Milk, Roasted Peanuts, Salt."
        for (market in listOf(Market.JP, Market.KR)) {
            val profile = UserProfile(
                allergies = setOf(Allergen.MILK, Allergen.PEANUT),
                selectedMarket = market,
                importedFoodMode = false,
            )
            val result = analyzer.analyze("Imported Snack", label, profile, language = AppLanguage.ENGLISH)
            assertEquals(
                ProfileFitState.CONTAINS_YOURS,
                result.fitHeader?.state,
                "Market $market must NEVER drop user-declared allergies",
            )
            assertTrue(result.watchOutForYou.any { it.title.contains("Milk", ignoreCase = true) })
            assertTrue(result.watchOutForYou.any { it.title.contains("Peanut", ignoreCase = true) })
        }
    }

    // =========================================================================
    // A4: Non-English allergen terms (FR/DE/ES/IT/PT) + diacritic folding
    // =========================================================================

    @Test
    fun testA4FrenchGermanSpanishAllergenTermsMatched() {
        // French
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Lait entier en poudre", AllergenCategory.MILK))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Œufs frais", AllergenCategory.EGG))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Arachides grillées", AllergenCategory.PEANUT))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Farine de blé", AllergenCategory.WHEAT_GLUTEN))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Lécithine de soja", AllergenCategory.SOY))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Moutarde de Dijon", AllergenCategory.MUSTARD))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Céleri", AllergenCategory.CELERY))

        // German
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Vollmilchpulver", AllergenCategory.MILK))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Milch", AllergenCategory.MILK))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Hühnerei", AllergenCategory.EGG))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Erdnüsse", AllergenCategory.PEANUT))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Weizenmehl", AllergenCategory.WHEAT_GLUTEN))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Sojalecithin", AllergenCategory.SOY))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Senf", AllergenCategory.MUSTARD))

        // Spanish
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Leche desnatada", AllergenCategory.MILK))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Huevo en polvo", AllergenCategory.EGG))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Cacahuetes", AllergenCategory.PEANUT))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Harina de trigo", AllergenCategory.WHEAT_GLUTEN))
        assertNotNull(ProfileFitEvaluator.matchAllergenCategory("Mostaza", AllergenCategory.MUSTARD))

        // End-to-end multilingual label check
        val frLabel = "Ingrédients: Sucre, Lait entier, Farine de blé, Beurre de cacao."
        val frResult = analyzer.analyze(
            "Biscuit",
            frLabel,
            UserProfile(allergies = setOf(Allergen.MILK, Allergen.WHEAT_GLUTEN)),
            language = AppLanguage.ENGLISH,
        )
        assertEquals(ProfileFitState.CONTAINS_YOURS, frResult.fitHeader?.state)
        assertTrue(frResult.watchOutForYou.any { it.title.contains("Milk", ignoreCase = true) })
        assertTrue(frResult.watchOutForYou.any { it.title.contains("Wheat", ignoreCase = true) })

        // Non-English false positives remain whitelisted
        assertNull(ProfileFitEvaluator.matchAllergenCategory("Beurre de cacao", AllergenCategory.MILK))
        assertNull(ProfileFitEvaluator.matchAllergenCategory("Kakaobutter", AllergenCategory.MILK))
        assertNull(ProfileFitEvaluator.matchAllergenCategory("Noix de coco", AllergenCategory.TREE_NUTS))
    }

    @Test
    fun testA4DiacriticStrippedVietnameseOcrMatchesAllergensWithoutFalsePositives() {
        val ocrLabel = "Thanh phan: Sua bot nguyen kem, dau phong, duong, muoi."
        val profile = UserProfile(allergies = setOf(Allergen.MILK, Allergen.PEANUT, Allergen.FISH))
        val result = analyzer.analyze("Keo sua", ocrLabel, profile, language = AppLanguage.VIETNAMESE)

        assertEquals(ProfileFitState.CONTAINS_YOURS, result.fitHeader?.state)
        assertTrue(result.watchOutForYou.any { it.title.contains("Sữa", ignoreCase = true) })
        assertTrue(result.watchOutForYou.any { it.title.contains("Đậu phộng", ignoreCase = true) })
        assertFalse(result.watchOutForYou.any { it.title.contains("Cá", ignoreCase = true) })

        // Guard: "ca cao" / "ca phe" must NOT falsely match "cá" (fish)
        assertNull(ProfileFitEvaluator.matchAllergenCategory("Bot ca cao, ca phe", AllergenCategory.FISH))
    }

    // =========================================================================
    // B1: Thousands & decimal comma parsing in nutrition facts and PortionMath
    // =========================================================================

    @Test
    fun testB1LocaleNumbersInNutritionAndPortionMath() {
        assertEquals(1200.0, PortionMath.parseLocaleNumber("1,200"))
        assertEquals(1200.0, PortionMath.parseLocaleNumber("1.200"))
        assertEquals(12.5, PortionMath.parseLocaleNumber("12,5"))
        assertEquals(12.5, PortionMath.parseLocaleNumber("12.5"))
        assertEquals(0.8, PortionMath.parseLocaleNumber("0,8"))
        assertEquals(1200.5, PortionMath.parseLocaleNumber("1,200.5"))
        assertEquals(1200.5, PortionMath.parseLocaleNumber("1.200,5"))
        assertNull(PortionMath.parseLocaleNumber("12.05.2026"))

        val singleServingLabel = """
            INGREDIENTS: Water, Soybeans, Wheat, Salt.
            Nutrition Facts: Serving size 1 pouch (50g).
            Calories 1,200 kcal. Total Sugars 12,5g. Sodium 1,200mg.
        """.trimIndent()
        val result = analyzer.analyze("Soup Base", singleServingLabel, UserProfile(), language = AppLanguage.ENGLISH)

        val sodiumFact = result.nutritionHighlights.firstOrNull { it.name == "Sodium" }
        assertNotNull(sodiumFact)
        assertEquals("1200 mg", sodiumFact.amount)

        val sugarFact = result.nutritionHighlights.firstOrNull { it.name == "Sugars" }
        assertNotNull(sugarFact)
        assertEquals("12.5 g", sugarFact.amount)

        val fractionalServingsLabel = """
            INGREDIENTS: Water, Soybeans, Salt.
            Nutrition Facts: 2,5 servings per container. Serving size 1 pouch (50g).
            Total Sugars 12,5g. Sodium 1,200mg.
        """.trimIndent()
        val fractionalResult = analyzer.analyze("Multi Pouch", fractionalServingsLabel, UserProfile(), language = AppLanguage.ENGLISH)
        assertEquals(2.5, fractionalResult.portionInfo?.servingsPerContainer)

        // EU decimal comma gram sodium: "Sodium 0,8g" -> 800 mg
        val euLabel = "INGREDIENTS: Salt, Water.\nNutrition Facts: Sodium 0,8g."
        val euResult = analyzer.analyze("Broth", euLabel, UserProfile(), language = AppLanguage.ENGLISH)
        val euSodium = euResult.nutritionHighlights.firstOrNull { it.name == "Sodium" }
        assertNotNull(euSodium)
        assertEquals("800 mg", euSodium.amount)

        // PortionMath scaling handles comma-formatted input amounts
        val scaled = PortionMath.scaleNutritionFacts(
            facts = listOf(NutritionFact("Sodium", "1,200 mg"), NutritionFact("Sugars", "12,5 g")),
            mode = PortionMode.WHOLE_PACK,
            servingsPerContainer = 2.0,
            language = AppLanguage.ENGLISH,
        )
        assertEquals("2400 mg", scaled[0].amount)
        assertEquals("25 g", scaled[1].amount)
    }

    // =========================================================================
    // B2: Sugar percentage in ingredients must NEVER fabricate grams
    // =========================================================================

    @Test
    fun testB2SugarPercentageInIngredientsFabricatesNothing() {
        val ingredientsOnly = "INGREDIENTS: Rolled Oats, Sugar 2%, Sunflower Oil, Sea Salt."
        val result = analyzer.analyze("Oat Crackers", ingredientsOnly, UserProfile(), language = AppLanguage.ENGLISH)

        assertTrue(
            result.nutritionHighlights.none { it.name.contains("Sugar", ignoreCase = true) },
            "Sugar 2% in ingredients must NOT fabricate a Sugars nutrition fact: ${result.nutritionHighlights}",
        )

        // When followed by real Nutrition Facts, ignore "Sugar 2%" and extract real grams
        val withNutrition = """
            INGREDIENTS: Rolled Oats, Sugar 2%, Sunflower Oil, Sea Salt.
            Nutrition Facts: Calories 140. Total Sugars 14g. Sodium 120mg.
        """.trimIndent()
        val resultWithNutrition = analyzer.analyze("Oat Crackers", withNutrition, UserProfile(), language = AppLanguage.ENGLISH)
        val sugarFact = resultWithNutrition.nutritionHighlights.firstOrNull { it.name == "Sugars" }
        assertNotNull(sugarFact)
        assertEquals("14 g", sugarFact.amount)
    }

    // =========================================================================
    // B3: Shared sodium threshold (460 mg) + unit-aware comparisons
    // =========================================================================

    @Test
    fun testB3Sodium620MgProducesConsistentHighSodiumVerdict() {
        val label = """
            INGREDIENTS: Enriched Flour, Water, Yeast, Sea Salt.
            Nutrition Facts: Serving size 1 bowl. Servings per container: 1.
            Calories 280. Sodium 620 mg.
        """.trimIndent()
        val profile = UserProfile(
            avoidList = setOf(AvoidPreference.HIGH_SODIUM),
            goals = setOf(DietaryGoal.LOW_SODIUM),
            enabledAttentionFlags = setOf(AttentionFlag.SODIUM),
        )
        val result = analyzer.analyze("Savory Bowl", label, profile, language = AppLanguage.ENGLISH)

        // Fit header uses 460 mg threshold -> WORTH_NOTING
        assertEquals(ProfileFitState.WORTH_NOTING, result.fitHeader?.state)
        // WatchOut (HIGH_SODIUM avoid) agrees -> flagged!
        assertTrue(
            result.watchOutForYou.any { it.title.contains("Sodium", ignoreCase = true) },
            "620 mg sodium must trigger HIGH_SODIUM in watchOutForYou using shared 460 mg threshold",
        )
        // Nutrition highlight context agrees -> High sodium!
        val sodiumFact = result.nutritionHighlights.firstOrNull { it.name == "Sodium" }
        assertNotNull(sodiumFact)
        assertEquals("High sodium", sodiumFact.contextIndicator)
    }

    @Test
    fun testB3SodiumInGramsAndNoSpaceUnitsHandledCorrectly() {
        val label = """
            INGREDIENTS: Noodles, Seasoning Powder, Salt.
            Nutrition Facts: Serving size 1 pack. Servings per container: 1.
            Sodium 1.2g.
        """.trimIndent()
        val profile = UserProfile(
            avoidList = setOf(AvoidPreference.HIGH_SODIUM),
            enabledAttentionFlags = setOf(AttentionFlag.SODIUM),
        )
        val result = analyzer.analyze("Instant Noodles", label, profile, language = AppLanguage.ENGLISH)

        val sodiumFact = result.nutritionHighlights.firstOrNull { it.name == "Sodium" }
        assertNotNull(sodiumFact)
        assertEquals("1200 mg", sodiumFact.amount)
        assertEquals(ProfileFitState.WORTH_NOTING, result.fitHeader?.state)
        assertTrue(result.watchOutForYou.any { it.title.contains("Sodium", ignoreCase = true) })

        // Direct ProfileFitEvaluator unit-aware tests ("1.2 g" -> 1200 mg, "520mg" -> 520 mg)
        val directGramEval = ProfileFitEvaluator.evaluate(
            ProfileFitEvaluator.EvaluationInput(
                rawLabelText = "INGREDIENTS: Water, Salt.",
                ingredientTokens = listOf("Water", "Salt"),
                nutritionFacts = listOf(NutritionFact("Sodium", "1.2 g")),
                portionInfo = PortionInfo(servingsPerContainer = 1.0),
                userProfile = UserProfile(enabledAttentionFlags = setOf(AttentionFlag.SODIUM)),
                language = AppLanguage.ENGLISH,
            ),
        )
        assertEquals(ProfileFitState.WORTH_NOTING, directGramEval.state)
        assertTrue(directGramEval.matchedTerms.any { it.contains("1200mg") })

        val directNoSpaceEval = ProfileFitEvaluator.evaluate(
            ProfileFitEvaluator.EvaluationInput(
                rawLabelText = "INGREDIENTS: Water, Salt.",
                ingredientTokens = listOf("Water", "Salt"),
                nutritionFacts = listOf(NutritionFact("Sodium", "520mg")),
                portionInfo = PortionInfo(servingsPerContainer = 1.0),
                userProfile = UserProfile(enabledAttentionFlags = setOf(AttentionFlag.SODIUM)),
                language = AppLanguage.ENGLISH,
            ),
        )
        assertEquals(ProfileFitState.WORTH_NOTING, directNoSpaceEval.state)
        assertTrue(directNoSpaceEval.matchedTerms.any { it.contains("520mg") })
    }
}
