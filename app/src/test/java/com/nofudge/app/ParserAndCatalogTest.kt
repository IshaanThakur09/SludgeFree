package com.nofudge.app

import com.nofudge.app.data.FoodCatalog
import com.nofudge.app.data.GeminiMealParser
import com.nofudge.app.data.LoggedIngredient
import com.nofudge.app.data.MealSlot
import com.nofudge.app.data.MealTemplateRef
import com.nofudge.app.domain.ChatIntent
import com.nofudge.app.domain.LocalMealParser
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun variantStrictRawFoodMatching() {
        // Bug 2 root cause: "toned cow milk" must NOT fall back to IFCT_L002 (whole cow milk)
        assertEquals("STD_TONED_MILK", catalog.bestRawFoodMatch("toned cow milk")?.id)
        assertEquals("STD_TONED_MILK", catalog.bestRawFoodMatch("normal toned cow milk")?.id)
        assertEquals("STD_TONED_MILK", catalog.bestRawFoodMatch("toned milk")?.id)
        assertEquals("STD_SKIM_MILK", catalog.bestRawFoodMatch("skim milk")?.id)
        assertEquals("STD_SKIM_MILK", catalog.bestRawFoodMatch("double toned milk")?.id)
        assertEquals("IFCT_L001", catalog.bestRawFoodMatch("full cream milk")?.id)
        assertEquals("IFCT_L001", catalog.bestRawFoodMatch("buffalo milk")?.id)
        assertEquals("IFCT_L002", catalog.bestRawFoodMatch("whole cow milk")?.id)

        // Egg state & part qualifiers
        assertEquals("IFCT_M004", catalog.bestRawFoodMatch("boiled egg")?.id)
        assertEquals("IFCT_M001", catalog.bestRawFoodMatch("raw egg")?.id)
        assertEquals("IFCT_M001", catalog.bestRawFoodMatch("whole egg")?.id)
        assertEquals("IFCT_M005", catalog.bestRawFoodMatch("boiled egg white")?.id)

        // Tomato must NEVER fuzzy-match Potato ("tomato" vs "potato" has edit distance 2 on len 6)
        assertEquals("IFCT_D075", catalog.bestRawFoodMatch("small tomato")?.id)
        assertEquals("IFCT_D075", catalog.bestRawFoodMatch("small chopped tomato")?.id)
        assertEquals("IFCT_G018", catalog.bestRawFoodMatch("small chopped onion")?.id)

        // Bread variants
        assertEquals("STD_BREAD_BROWN", catalog.bestRawFoodMatch("toasted brown bread")?.id)
        assertEquals("STD_BREAD_WHITE", catalog.bestRawFoodMatch("white bread")?.id)

        // Composite bhurji dish names must not silently collapse to a single plain egg
        assertNull(catalog.bestRawFoodMatch("egg bhurji"))
        assertNull(catalog.bestRawFoodMatch("anda bhurji"))
    }

    @Test
    fun localEggBhurjiRecipeIsNotCorrupted() {
        val bhurji = catalog.recipeById("REC_EGG_BHURJI")
        assertNotNull(bhurji)
        val macros = catalog.macrosForRecipe(bhurji!!, 1.0)
        assertTrue("REC_EGG_BHURJI kcal=${macros.kcal}", macros.kcal in 195.0..235.0)
        assertTrue("REC_EGG_BHURJI fat=${macros.fat}", macros.fat in 13.0..18.0)
        assertTrue("REC_EGG_BHURJI carbs=${macros.carbs}", macros.carbs > 2.0)
        assertTrue("REC_EGG_BHURJI fiber=${macros.fiber}", macros.fiber > 0.5)
    }

    @Test
    fun dec21FullDayReproductionThroughResolver() {
        val gemini = GeminiMealParser(catalog)
        val userPrompt = """
            - 2 standard 70g packets of Maggi Masala instant noodles (140g dry noodles total), boiled with extra plain water (no oil/butter/cheese)
            - 3 medium whole boiled eggs (plain)
            - 2 medium ripe bananas (~200g total) + 1 medium guava (~100g)
            - 1 plain brown bread slice (~28g) + 3 toasted brown bread slices (~84g) with 8g desi ghee TOTAL and 10g white sugar TOTAL across the 3 slices
            - 1 shake blended ONLY with: 450ml normal toned cow milk, 50g dry plain Saffola oats, 25g creamy peanut butter, 12g raw cashews, 12g honey
            - Home-style anda bhurji: 2 medium whole eggs, 1 small chopped onion, 1 small chopped tomato, 5g (~1 tsp) cooking oil
            - 3 medium whole-wheat rotis (~100g dry atta total) with 8g desi ghee TOTAL across all 3 rotis
        """.trimIndent()

        // Nut butter must NOT be mistaken for cooking oil/butter
        assertEquals(8.0, gemini.extractMaxStatedOilGrams(userPrompt) ?: -1.0, 0.01)

        fun ing(name: String, grams: Double, isOil: Boolean = false) = JSONObject().apply {
            put("name", name)
            put("grams", grams)
            put("isOil", isOil)
        }

        val dishes = JSONArray().apply {
            put(JSONObject().apply {
                put("dishName", "Maggi Masala")
                put("portionLabel", "2 packets (140g dry)")
                put("mealType", "lunch")
                put("ingredients", JSONArray().apply {
                    put(ing("maggi masala", 140.0))
                    put(ing("extra oil", 0.0, isOil = true)) // 0g must be skipped, not coerced to 1g
                })
            })
            put(JSONObject().apply {
                put("dishName", "Boiled Eggs")
                put("portionLabel", "3 medium")
                put("mealType", "breakfast")
                put("ingredients", JSONArray().apply {
                    put(ing("boiled egg", 150.0))
                })
            })
            put(JSONObject().apply {
                put("dishName", "Fruits")
                put("portionLabel", "2 bananas, 1 guava")
                put("mealType", "snack")
                put("ingredients", JSONArray().apply {
                    put(ing("ripe banana", 200.0))
                    put(ing("guava", 100.0))
                })
            })
            put(JSONObject().apply {
                put("dishName", "Brown Bread with Ghee & Sugar")
                put("portionLabel", "4 slices")
                put("mealType", "breakfast")
                put("ingredients", JSONArray().apply {
                    put(ing("toasted brown bread", 112.0))
                    put(ing("desi ghee", 8.0, isOil = true))
                    put(ing("white sugar", 10.0))
                })
            })
            put(JSONObject().apply {
                put("dishName", "Oats & Peanut Butter Shake")
                put("portionLabel", "1 shake")
                put("mealType", "snack")
                put("ingredients", JSONArray().apply {
                    put(ing("normal toned cow milk", 450.0))
                    put(ing("dry plain saffola oats", 50.0))
                    put(ing("creamy peanut butter", 25.0))
                    put(ing("raw cashews", 12.0))
                    put(ing("honey", 12.0))
                })
            })
            put(JSONObject().apply {
                put("dishName", "Anda Bhurji")
                put("portionLabel", "2 eggs")
                put("mealType", "dinner")
                put("ingredients", JSONArray().apply {
                    put(ing("whole egg raw", 100.0))
                    put(ing("small chopped onion", 40.0))
                    put(ing("small chopped tomato", 50.0))
                    put(ing("cooking oil", 5.0, isOil = true))
                })
            })
            put(JSONObject().apply {
                put("dishName", "Whole Wheat Roti with Ghee")
                put("portionLabel", "3 rotis")
                put("mealType", "dinner")
                put("ingredients", JSONArray().apply {
                    put(ing("whole wheat flour", 100.0))
                    put(ing("desi ghee", 8.0, isOil = true))
                })
            })
        }

        val (meals, warnings) = gemini.resolveDishesArray(dishes, "2026-12-21", MealSlot.LUNCH, userPrompt)
        assertTrue("Unexpected warnings: $warnings", warnings.isEmpty())
        assertEquals(7, meals.size)

        val maggi = meals[0]
        assertEquals("0g oil must be dropped", 1, maggi.ingredients.size)

        val bread = meals[3]
        assertEquals("Ghee must be pooled once (8g)", 8.0, bread.primaryOilIngredient!!.grams, 0.01)

        val shake = meals[4]
        assertEquals("STD_TONED_MILK", shake.ingredients[0].foodId)
        assertTrue("Shake kcal=${shake.macros.kcal}", shake.macros.kcal in 680.0..735.0)
        assertTrue("Shake fat=${shake.macros.fat}", shake.macros.fat in 32.0..36.0)

        val bhurji = meals[5]
        assertEquals("AI→DB", bhurji.originTag)
        assertTrue("Bhurji kcal=${bhurji.macros.kcal}", bhurji.macros.kcal in 210.0..250.0)
        assertTrue("Bhurji fat=${bhurji.macros.fat}", bhurji.macros.fat in 14.0..19.0)
        assertTrue("Bhurji carbs=${bhurji.macros.carbs}", bhurji.macros.carbs > 0.0)
        assertTrue("Bhurji fiber=${bhurji.macros.fiber}", bhurji.macros.fiber > 0.0)

        val roti = meals[6]
        assertEquals("Roti ghee must be pooled once (8g)", 8.0, roti.primaryOilIngredient!!.grams, 0.01)

        val totalKcal = meals.sumOf { it.macros.kcal }
        assertTrue("Total kcal=$totalKcal", totalKcal in 2770.0..2920.0)
    }

    @Test
    fun oilSanityCheckWarnsOnGhostOilInflation() {
        val gemini = GeminiMealParser(catalog)
        val userPrompt = "Home-style anda bhurji: 2 medium whole eggs, 1 small chopped onion, 1 small chopped tomato, 5g (~1 tsp) cooking oil"
        val dishes = JSONArray().apply {
            put(JSONObject().apply {
                put("dishName", "Anda Bhurji")
                put("portionLabel", "2 eggs")
                put("mealType", "dinner")
                put("ingredients", JSONArray().apply {
                    put(JSONObject().apply {
                        put("name", "whole egg raw")
                        put("grams", 100.0)
                        put("isOil", false)
                    })
                    put(JSONObject().apply {
                        put("name", "vegetable oil")
                        put("grams", 55.0)
                        put("isOil", true)
                    })
                })
            })
        }
        val (_, warnings) = gemini.resolveDishesArray(dishes, "2026-12-21", MealSlot.DINNER, userPrompt)
        assertEquals(1, warnings.size)
        assertTrue(warnings[0].contains("55.0g"))
        assertTrue(warnings[0].contains("5.0g"))
    }

    @Test
    fun savedAndRecentTemplateReplayAndTweaks() {
        val gemini = GeminiMealParser(catalog)
        val milk = catalog.foodById("STD_TONED_MILK")!!
        val oats = catalog.foodById("STD_OATS")!!
        val pb = catalog.foodById("STD_PEANUT_BUTTER")!!
        val honey = catalog.foodById("STD_HONEY")!!

        val shakeIngs = listOf(
            LoggedIngredient(id = 11L, foodId = milk.id, name = milk.name, source = milk.source, grams = 450.0, isOil = false, per100 = milk.per100),
            LoggedIngredient(id = 12L, foodId = oats.id, name = oats.name, source = oats.source, grams = 50.0, isOil = false, per100 = oats.per100),
            LoggedIngredient(id = 13L, foodId = pb.id, name = pb.name, source = pb.source, grams = 25.0, isOil = false, per100 = pb.per100),
            LoggedIngredient(id = 14L, foodId = honey.id, name = honey.name, source = honey.source, grams = 12.0, isOil = false, per100 = honey.per100)
        )
        val saved = MealTemplateRef(
            refId = "S:CUST_1",
            name = "Oats & PB Shake",
            mealSlot = MealSlot.BREAKFAST,
            unitLabel = "1 shake",
            ingredients = shakeIngs,
            originTag = "Saved"
        )
        val repeated = saved.copy(refId = "H:42", originTag = "Repeated", frequency = 5, isYesterday = true)

        // 1. Exact Saved replay (empty ingredients)
        val replaySaved = JSONArray().apply {
            put(JSONObject().apply {
                put("dishName", "Oats & PB Shake")
                put("portionLabel", "1 serving")
                put("reuseRef", "S:CUST_1")
                put("mealType", "breakfast")
                put("ingredients", JSONArray())
            })
        }
        val (savedMeals, savedWarnings) = gemini.resolveDishesArray(replaySaved, "2026-12-24", MealSlot.BREAKFAST, "shake", listOf(saved, repeated))
        assertTrue(savedWarnings.isEmpty())
        assertEquals(1, savedMeals.size)
        assertEquals("Saved", savedMeals[0].originTag)
        assertEquals(4, savedMeals[0].ingredients.size)
        assertEquals(0L, savedMeals[0].ingredients[0].id)
        assertEquals(450.0, savedMeals[0].ingredients[0].grams, 0.01)
        assertEquals("1 shake", savedMeals[0].unitLabel)

        // 2. Repeated replay with 0.5x servings scaling
        val replayHalf = JSONArray().apply {
            put(JSONObject().apply {
                put("dishName", "Oats & PB Shake")
                put("portionLabel", "1 serving")
                put("reuseRef", "H:42")
                put("servings", 0.5)
                put("mealType", "snack")
                put("ingredients", JSONArray())
            })
        }
        val (halfMeals, _) = gemini.resolveDishesArray(replayHalf, "2026-12-24", MealSlot.SNACK, "half shake", listOf(saved, repeated))
        assertEquals(1, halfMeals.size)
        assertEquals("Repeated", halfMeals[0].originTag)
        assertEquals(0.5, halfMeals[0].servings, 0.01)
        assertEquals("0.5× 1 shake", halfMeals[0].unitLabel)
        assertEquals(225.0, halfMeals[0].ingredients[0].grams, 0.01)
        assertEquals(25.0, halfMeals[0].ingredients[1].grams, 0.01)

        // 3. Inline tweak (modified ingredients provided) overrides reuseRef replay
        val tweaked = JSONArray().apply {
            put(JSONObject().apply {
                put("dishName", "Oats & PB Shake")
                put("portionLabel", "1 shake (no honey)")
                put("reuseRef", "S:CUST_1")
                put("ingredients", JSONArray().apply {
                    put(JSONObject().put("name", "toned milk").put("grams", 450.0).put("isOil", false))
                    put(JSONObject().put("name", "dry oats").put("grams", 50.0).put("isOil", false))
                    put(JSONObject().put("name", "peanut butter").put("grams", 30.0).put("isOil", false))
                })
            })
        }
        val (tweakedMeals, _) = gemini.resolveDishesArray(tweaked, "2026-12-24", MealSlot.SNACK, "shake with 30g pb no honey", listOf(saved, repeated))
        assertEquals(1, tweakedMeals.size)
        assertEquals("AI→DB", tweakedMeals[0].originTag)
        assertEquals(3, tweakedMeals[0].ingredients.size)
        assertEquals(30.0, tweakedMeals[0].ingredients[2].grams, 0.01)

        // 4. Invalid reuseRef with empty ingredients produces no bogus meal
        val badRef = JSONArray().apply {
            put(JSONObject().apply {
                put("dishName", "Mystery Shake")
                put("portionLabel", "1 serving")
                put("reuseRef", "H:99999")
                put("ingredients", JSONArray())
            })
        }
        val (badMeals, _) = gemini.resolveDishesArray(badRef, "2026-12-24", MealSlot.SNACK, "shake", listOf(saved, repeated))
        assertTrue(badMeals.isEmpty())
    }

    @Test
    fun threeBesanChillasAreAlwaysDeterministic() {
        val run1 = (parser.parse("3 besan chillas", "2026-12-23", MealSlot.BREAKFAST) as ChatIntent.LogMeals)
        val run2 = (parser.parse("3 besan ka chilla", "2026-12-24", MealSlot.BREAKFAST) as ChatIntent.LogMeals)
        val run3 = (parser.parse("3 besan chila", "2026-12-24", MealSlot.LUNCH) as ChatIntent.LogMeals)

        assertTrue(run1.unmatched.isEmpty())
        assertEquals(1, run1.meals.size)
        assertEquals("Besan ka Chilla", run1.meals[0].name)
        assertEquals(3.0, run1.meals[0].servings, 0.001)

        assertEquals(run1.meals[0].macros.kcal, run2.meals[0].macros.kcal, 0.001)
        assertEquals(run1.meals[0].macros.protein, run2.meals[0].macros.protein, 0.001)
        assertEquals(run1.meals[0].macros.carbs, run2.meals[0].macros.carbs, 0.001)
        assertEquals(run1.meals[0].macros.fat, run2.meals[0].macros.fat, 0.001)
        assertEquals(run1.meals[0].macros.kcal, run3.meals[0].macros.kcal, 0.001)
        assertEquals(run1.meals[0].macros.protein, run3.meals[0].macros.protein, 0.001)

        val idx = catalog.compactRecipeIndex()
        assertTrue(idx.contains("REC_BESAN_CHILLA|Besan ka Chilla|chilla"))
        assertTrue(idx.lines().size >= 70)
    }

    @Test
    fun verifiedRecipeIdLockingAndExplicitOverride() {
        val gemini = GeminiMealParser(catalog)
        val expected3 = catalog.macrosForRecipe(catalog.recipeById("REC_BESAN_CHILLA")!!, 3.0)

        // 1. Exact recipeId with empty ingredients locks to DB recipe x servings
        val byId = JSONArray().apply {
            put(JSONObject().apply {
                put("dishName", "besan chilla")
                put("recipeId", "REC_BESAN_CHILLA")
                put("servings", 3.0)
                put("portionLabel", "1 serving")
                put("ingredients", JSONArray())
            })
        }
        val (mealsById, warnings1) = gemini.resolveDishesArray(byId, "2026-12-25", MealSlot.BREAKFAST, "3 besan chilla")
        assertTrue(warnings1.isEmpty())
        assertEquals(1, mealsById.size)
        assertEquals("Besan ka Chilla", mealsById[0].name)
        assertEquals("AI→DB", mealsById[0].originTag)
        assertEquals("3 chilla", mealsById[0].unitLabel)
        assertEquals(expected3.kcal, mealsById[0].macros.kcal, 0.1)
        assertEquals(expected3.protein, mealsById[0].macros.protein, 0.1)

        // 2. Fuzzy dishName fallback when recipeId omitted and servings parsed from portionLabel
        val byName = JSONArray().apply {
            put(JSONObject().apply {
                put("dishName", "besan chilla")
                put("portionLabel", "3 chilla")
                put("ingredients", JSONArray())
            })
        }
        val (mealsByName, _) = gemini.resolveDishesArray(byName, "2026-12-25", MealSlot.BREAKFAST, "3 besan chilla")
        assertEquals(1, mealsByName.size)
        assertEquals("Besan ka Chilla", mealsByName[0].name)
        assertEquals(expected3.kcal, mealsByName[0].macros.kcal, 0.1)

        // 3. Explicit ingredients override recipeId so DECOMPOSE EXPLICIT RECIPES rule is respected
        val explicit = JSONArray().apply {
            put(JSONObject().apply {
                put("dishName", "Besan ka Chilla")
                put("recipeId", "REC_BESAN_CHILLA")
                put("portionLabel", "1 custom chilla")
                put("ingredients", JSONArray().apply {
                    put(JSONObject().put("name", "besan").put("grams", 50.0).put("isOil", false))
                    put(JSONObject().put("name", "ghee").put("grams", 10.0).put("isOil", true))
                })
            })
        }
        val (explicitMeals, _) = gemini.resolveDishesArray(explicit, "2026-12-25", MealSlot.BREAKFAST, "1 chilla with 50g besan and 10g ghee")
        assertEquals(1, explicitMeals.size)
        assertEquals(2, explicitMeals[0].ingredients.size)
        assertEquals(50.0, explicitMeals[0].ingredients[0].grams, 0.01)
    }
}
