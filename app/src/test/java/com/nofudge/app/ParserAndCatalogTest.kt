package com.nofudge.app

import com.nofudge.app.data.FoodCatalog
import com.nofudge.app.data.MealSlot
import com.nofudge.app.domain.ChatIntent
import com.nofudge.app.domain.LocalMealParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ParserAndCatalogTest {

    private lateinit var catalog: FoodCatalog
    private lateinit var parser: LocalMealParser

    @Before
    fun setup() {
        val assetsDir = File("src/main/assets")
        val ifct = File(assetsDir, "ifct2017_foods.json").readText()
        val pantry = File(assetsDir, "pantry_foods.json").readText()
        val recipes = File(assetsDir, "indian_recipes.json").readText()
        catalog = FoodCatalog(ifct, pantry, recipes)
        parser = LocalMealParser(catalog)
    }

    @Test
    fun catalogCountsAndAuditedFixes() {
        assertEquals(543, catalog.ifctCount()) // 542 official IFCT + 1 IFCT-derived Besan entry
        assertTrue(catalog.recipesCount() >= 70)
        assertTrue(catalog.pantryCount() >= 40)

        val ghee = catalog.foodById("IFCT_T013")
        assertNotNull(ghee)
        assertEquals(900.0, ghee!!.per100.kcal, 1.0)

        val chickenLeg = catalog.foodById("IFCT_N001")
        assertNotNull(chickenLeg)
        assertEquals(191.5, chickenLeg!!.per100.kcal, 1.5)
    }

    @Test
    fun parseBesanChillaAndDahi() {
        val res = parser.parse("2 besan ka chilla, 1 katori dahi", "2026-12-23", MealSlot.BREAKFAST)
        assertTrue(res is ChatIntent.LogMeals)
        val log = res as ChatIntent.LogMeals
        assertEquals("Expected 2 meals, unmatched=${log.unmatched}", 2, log.meals.size)
        assertTrue(log.unmatched.isEmpty())
        assertEquals("Besan ka Chilla", log.meals[0].name)
        assertEquals(2.0, log.meals[0].servings, 0.01)
        assertTrue(log.meals[0].macros.kcal in 280.0..330.0)
        assertTrue(log.meals[1].name.contains("Curd", ignoreCase = true))
        assertTrue(log.meals[1].macros.kcal in 80.0..105.0)
    }

    @Test
    fun parseHindiNumbersAndMealSlot() {
        val res = parser.parse("subah 100g paneer bhurji aur do roti", "2026-12-23", MealSlot.DINNER)
        val log = res as ChatIntent.LogMeals
        assertEquals(2, log.meals.size)
        assertEquals(MealSlot.BREAKFAST, log.meals[0].mealSlot)
        assertEquals("Paneer Bhurji", log.meals[0].name)
        assertEquals("Gehu Roti / Chapati", log.meals[1].name)
        assertEquals(2.0, log.meals[1].servings, 0.01)
    }

    @Test
    fun parseEggsAndWhey() {
        val res = parser.parse("3 boiled eggs + 1 scoop whey", "2026-12-23", MealSlot.SNACK)
        val log = res as ChatIntent.LogMeals
        assertEquals(2, log.meals.size)
        assertEquals(3.0, log.meals[0].servings, 0.01)
        assertTrue(log.meals[0].macros.protein in 18.0..22.0)
        assertTrue(log.meals[1].macros.protein in 22.0..26.0)
    }

    @Test
    fun parseCommandsAndUnmatched() {
        assertTrue(parser.parse("kitna protein bacha", "2026-12-23", MealSlot.LUNCH) is ChatIntent.Remaining)
        assertTrue(parser.parse("undo", "2026-12-23", MealSlot.LUNCH) is ChatIntent.UndoLast)
        assertTrue(parser.parse("double kar do", "2026-12-23", MealSlot.LUNCH) is ChatIntent.TweakLastPortion)

        val oil = parser.parse("ghee 1 tbsp kar do", "2026-12-23", MealSlot.LUNCH) as ChatIntent.TweakLastOil
        assertEquals(15.0, oil.newGrams, 0.01)

        val unknown = parser.parse("xyzzy quantum biscuit", "2026-12-23", MealSlot.LUNCH) as ChatIntent.LogMeals
        assertTrue(unknown.meals.isEmpty())
        assertEquals(1, unknown.unmatched.size)

        val del = parser.parse("remove chicken", "2026-12-23", MealSlot.LUNCH) as ChatIntent.DeleteMatching
        assertEquals("chicken", del.query)

        val del2 = parser.parse("delete the marie biscuit", "2026-12-23", MealSlot.LUNCH) as ChatIntent.DeleteMatching
        assertEquals("marie biscuit", del2.query)

        val corr = parser.parse("yo actually I only ate 2 mb", "2026-12-23", MealSlot.LUNCH) as ChatIntent.LogMeals
        assertTrue(corr.meals.isEmpty())
        assertEquals(1, corr.unmatched.size)

        val thx = parser.parse("thanks", "2026-12-23", MealSlot.LUNCH) as ChatIntent.LogMeals
        assertTrue("thanks must never match a food like jackfruit!", thx.meals.isEmpty())
        assertEquals(1, thx.unmatched.size)

        val tired = parser.parse("im tired boss", "2026-12-23", MealSlot.LUNCH) as ChatIntent.LogMeals
        assertTrue(tired.meals.isEmpty())
    }

    @Test
    fun geminiRawIngredientMatcherHitsIfct() {
        val besan = catalog.bestRawFoodMatch("besan")
        assertNotNull(besan)
        assertTrue(besan!!.id == "IFCT_B001" || besan.id == "STD_CHICKPEA_FLOUR_BESAN")
        val onion = catalog.bestRawFoodMatch("pyaaz")
        assertNotNull(onion)
        assertTrue(onion!!.name.contains("Onion", ignoreCase = true))
        val ghee = catalog.bestRawFoodMatch("desi ghee")
        assertNotNull(ghee)
        assertEquals("IFCT_T013", ghee!!.id)
    }
}
