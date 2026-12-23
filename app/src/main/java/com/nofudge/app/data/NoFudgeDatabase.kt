package com.nofudge.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

class NoFudgeDatabase(context: Context) : SQLiteOpenHelper(context, "nofudge.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE chat_messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                date_key TEXT NOT NULL,
                role TEXT NOT NULL,
                type TEXT NOT NULL,
                text TEXT NOT NULL,
                photo_path TEXT,
                meal_ids_json TEXT NOT NULL DEFAULT '[]',
                unmatched_query TEXT,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_chat_date ON chat_messages(date_key, timestamp)")

        db.execSQL(
            """
            CREATE TABLE logged_meals (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                date_key TEXT NOT NULL,
                message_id INTEGER NOT NULL,
                name TEXT NOT NULL,
                meal_slot TEXT NOT NULL,
                servings REAL NOT NULL,
                unit_label TEXT NOT NULL,
                origin_tag TEXT NOT NULL,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_meals_date ON logged_meals(date_key, timestamp)")

        db.execSQL(
            """
            CREATE TABLE logged_ingredients (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                meal_id INTEGER NOT NULL,
                food_id TEXT NOT NULL,
                name TEXT NOT NULL,
                source TEXT NOT NULL,
                grams REAL NOT NULL,
                is_oil INTEGER NOT NULL DEFAULT 0,
                kcal_100 REAL NOT NULL,
                protein_100 REAL NOT NULL,
                carbs_100 REAL NOT NULL,
                fat_100 REAL NOT NULL,
                fiber_100 REAL NOT NULL,
                ca_100 REAL NOT NULL DEFAULT 0,
                fe_100 REAL NOT NULL DEFAULT 0,
                FOREIGN KEY(meal_id) REFERENCES logged_meals(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_ing_meal ON logged_ingredients(meal_id)")

        db.execSQL(
            """
            CREATE TABLE custom_foods (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                group_name TEXT NOT NULL,
                aliases_json TEXT NOT NULL,
                kcal REAL NOT NULL,
                protein REAL NOT NULL,
                carbs REAL NOT NULL,
                fat REAL NOT NULL,
                fiber REAL NOT NULL,
                unit_name TEXT NOT NULL,
                unit_grams REAL NOT NULL,
                recipe_json TEXT
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE water_logs (
                date_key TEXT PRIMARY KEY,
                total_ml INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun insertMessage(msg: ChatMessage): Long {
        val cv = ContentValues().apply {
            put("date_key", msg.dateKey)
            put("role", msg.role.name)
            put("type", msg.type.name)
            put("text", msg.text)
            put("photo_path", msg.photoPath)
            put("meal_ids_json", JSONArray(msg.mealIds).toString())
            put("unmatched_query", msg.unmatchedQuery)
            put("timestamp", msg.timestamp)
        }
        return writableDatabase.insert("chat_messages", null, cv)
    }

    fun updateMessageMealIds(messageId: Long, mealIds: List<Long>) {
        val cv = ContentValues().apply {
            put("meal_ids_json", JSONArray(mealIds).toString())
        }
        writableDatabase.update("chat_messages", cv, "id = ?", arrayOf(messageId.toString()))
    }

    fun deleteMessage(messageId: Long) {
        writableDatabase.delete("chat_messages", "id = ?", arrayOf(messageId.toString()))
    }

    fun getMessagesForDate(dateKey: String): List<ChatMessage> {
        val list = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            "SELECT * FROM chat_messages WHERE date_key = ? ORDER BY timestamp ASC, id ASC",
            arrayOf(dateKey)
        ).use { c ->
            while (c.moveToNext()) {
                val idsArr = JSONArray(c.getString(c.getColumnIndexOrThrow("meal_ids_json")))
                val ids = mutableListOf<Long>()
                for (i in 0 until idsArr.length()) ids.add(idsArr.getLong(i))
                list.add(
                    ChatMessage(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        dateKey = c.getString(c.getColumnIndexOrThrow("date_key")),
                        role = ChatRole.valueOf(c.getString(c.getColumnIndexOrThrow("role"))),
                        type = ChatMessageType.valueOf(c.getString(c.getColumnIndexOrThrow("type"))),
                        text = c.getString(c.getColumnIndexOrThrow("text")),
                        photoPath = c.getString(c.getColumnIndexOrThrow("photo_path")),
                        mealIds = ids,
                        unmatchedQuery = c.getString(c.getColumnIndexOrThrow("unmatched_query")),
                        timestamp = c.getLong(c.getColumnIndexOrThrow("timestamp"))
                    )
                )
            }
        }
        return list
    }

    fun insertMeal(meal: LoggedMeal): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("date_key", meal.dateKey)
                put("message_id", meal.messageId)
                put("name", meal.name)
                put("meal_slot", meal.mealSlot.name)
                put("servings", meal.servings)
                put("unit_label", meal.unitLabel)
                put("origin_tag", meal.originTag)
                put("timestamp", meal.timestamp)
            }
            val mealId = db.insert("logged_meals", null, cv)
            meal.ingredients.forEach { insertIngredientRow(db, mealId, it) }
            db.setTransactionSuccessful()
            return mealId
        } finally {
            db.endTransaction()
        }
    }

    private fun insertIngredientRow(db: SQLiteDatabase, mealId: Long, ing: LoggedIngredient) {
        val iv = ContentValues().apply {
            put("meal_id", mealId)
            put("food_id", ing.foodId)
            put("name", ing.name)
            put("source", ing.source.name)
            put("grams", ing.grams)
            put("is_oil", if (ing.isOil) 1 else 0)
            put("kcal_100", ing.per100.kcal)
            put("protein_100", ing.per100.protein)
            put("carbs_100", ing.per100.carbs)
            put("fat_100", ing.per100.fat)
            put("fiber_100", ing.per100.fiber)
            put("ca_100", ing.per100.caMg)
            put("fe_100", ing.per100.feMg)
        }
        db.insert("logged_ingredients", null, iv)
    }

    fun updateIngredientGrams(ingredientId: Long, grams: Double) {
        val cv = ContentValues().apply { put("grams", grams.coerceAtLeast(0.0)) }
        writableDatabase.update("logged_ingredients", cv, "id = ?", arrayOf(ingredientId.toString()))
    }

    fun updateMealServings(meal: LoggedMeal, newServings: Double, newUnitLabel: String? = null) {
        val db = writableDatabase
        val safeNew = newServings.coerceIn(0.15, 25.0)
        val ratio = if (meal.servings > 0.0) safeNew / meal.servings else 1.0
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("servings", safeNew)
                if (!newUnitLabel.isNullOrBlank()) put("unit_label", newUnitLabel)
            }
            db.update("logged_meals", cv, "id = ?", arrayOf(meal.id.toString()))
            meal.ingredients.forEach { ing ->
                val iv = ContentValues().apply {
                    put("grams", FoodCatalog.round1(ing.grams * ratio))
                }
                db.update("logged_ingredients", iv, "id = ?", arrayOf(ing.id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updateMealSlot(mealId: Long, slot: MealSlot) {
        val cv = ContentValues().apply { put("meal_slot", slot.name) }
        writableDatabase.update("logged_meals", cv, "id = ?", arrayOf(mealId.toString()))
    }

    fun deleteMeal(mealId: Long) {
        writableDatabase.delete("logged_meals", "id = ?", arrayOf(mealId.toString()))
    }

    fun getMealsForDate(dateKey: String): List<LoggedMeal> {
        val meals = mutableListOf<LoggedMeal>()
        readableDatabase.rawQuery(
            "SELECT * FROM logged_meals WHERE date_key = ? ORDER BY timestamp ASC, id ASC",
            arrayOf(dateKey)
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(c.getColumnIndexOrThrow("id"))
                meals.add(
                    LoggedMeal(
                        id = id,
                        dateKey = c.getString(c.getColumnIndexOrThrow("date_key")),
                        messageId = c.getLong(c.getColumnIndexOrThrow("message_id")),
                        name = c.getString(c.getColumnIndexOrThrow("name")),
                        mealSlot = MealSlot.fromStorage(c.getString(c.getColumnIndexOrThrow("meal_slot"))),
                        servings = c.getDouble(c.getColumnIndexOrThrow("servings")),
                        unitLabel = c.getString(c.getColumnIndexOrThrow("unit_label")),
                        originTag = c.getString(c.getColumnIndexOrThrow("origin_tag")),
                        ingredients = getIngredientsForMeal(id),
                        timestamp = c.getLong(c.getColumnIndexOrThrow("timestamp"))
                    )
                )
            }
        }
        return meals
    }

    private fun getIngredientsForMeal(mealId: Long): List<LoggedIngredient> {
        val list = mutableListOf<LoggedIngredient>()
        readableDatabase.rawQuery(
            "SELECT * FROM logged_ingredients WHERE meal_id = ? ORDER BY id ASC",
            arrayOf(mealId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val srcName = c.getString(c.getColumnIndexOrThrow("source"))
                val src = FoodSource.entries.firstOrNull { it.name == srcName } ?: FoodSource.STD
                list.add(
                    LoggedIngredient(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        foodId = c.getString(c.getColumnIndexOrThrow("food_id")),
                        name = c.getString(c.getColumnIndexOrThrow("name")),
                        source = src,
                        grams = c.getDouble(c.getColumnIndexOrThrow("grams")),
                        isOil = c.getInt(c.getColumnIndexOrThrow("is_oil")) == 1,
                        per100 = Macros(
                            kcal = c.getDouble(c.getColumnIndexOrThrow("kcal_100")),
                            protein = c.getDouble(c.getColumnIndexOrThrow("protein_100")),
                            carbs = c.getDouble(c.getColumnIndexOrThrow("carbs_100")),
                            fat = c.getDouble(c.getColumnIndexOrThrow("fat_100")),
                            fiber = c.getDouble(c.getColumnIndexOrThrow("fiber_100")),
                            caMg = c.getDouble(c.getColumnIndexOrThrow("ca_100")),
                            feMg = c.getDouble(c.getColumnIndexOrThrow("fe_100"))
                        )
                    )
                )
            }
        }
        return list
    }

    fun getWaterMl(dateKey: String): Int {
        readableDatabase.rawQuery(
            "SELECT total_ml FROM water_logs WHERE date_key = ?",
            arrayOf(dateKey)
        ).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    fun addWaterMl(dateKey: String, deltaMl: Int): Int {
        val next = (getWaterMl(dateKey) + deltaMl).coerceAtLeast(0)
        val cv = ContentValues().apply {
            put("date_key", dateKey)
            put("total_ml", next)
        }
        writableDatabase.insertWithOnConflict("water_logs", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return next
    }

    fun saveCustomFood(item: FoodItem) {
        val cv = ContentValues().apply {
            put("id", item.id)
            put("name", item.name)
            put("group_name", item.group)
            put("aliases_json", JSONArray(item.aliases).toString())
            put("kcal", item.per100.kcal)
            put("protein", item.per100.protein)
            put("carbs", item.per100.carbs)
            put("fat", item.per100.fat)
            put("fiber", item.per100.fiber)
            put("unit_name", item.unitName)
            put("unit_grams", item.unitGrams)
            putNull("recipe_json")
        }
        writableDatabase.insertWithOnConflict("custom_foods", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun saveCustomRecipe(def: RecipeDef) {
        val cv = ContentValues().apply {
            put("id", def.id)
            put("name", def.name)
            put("group_name", def.category)
            put("aliases_json", JSONArray(def.aliases).toString())
            put("kcal", 0.0)
            put("protein", 0.0)
            put("carbs", 0.0)
            put("fat", 0.0)
            put("fiber", 0.0)
            put("unit_name", def.defaultUnit)
            put("unit_grams", 100.0)
            put("recipe_json", FoodCatalog.recipeToJson(def))
        }
        writableDatabase.insertWithOnConflict("custom_foods", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteCustomEntry(id: String) {
        writableDatabase.delete("custom_foods", "id = ?", arrayOf(id))
    }

    fun loadCustomEntries(): Pair<List<FoodItem>, List<RecipeDef>> {
        val foods = mutableListOf<FoodItem>()
        val recipes = mutableListOf<RecipeDef>()
        readableDatabase.rawQuery("SELECT * FROM custom_foods ORDER BY rowid DESC", null).use { c ->
            while (c.moveToNext()) {
                val recipeJson = c.getString(c.getColumnIndexOrThrow("recipe_json"))
                if (!recipeJson.isNullOrBlank()) {
                    recipes.add(FoodCatalog.recipeFromJson(JSONObject(recipeJson), FoodSource.CUSTOM))
                } else {
                    val arr = JSONArray(c.getString(c.getColumnIndexOrThrow("aliases_json")))
                    val aliases = mutableListOf<String>()
                    for (i in 0 until arr.length()) aliases.add(arr.getString(i))
                    foods.add(
                        FoodItem(
                            id = c.getString(c.getColumnIndexOrThrow("id")),
                            name = c.getString(c.getColumnIndexOrThrow("name")),
                            group = c.getString(c.getColumnIndexOrThrow("group_name")),
                            source = FoodSource.CUSTOM,
                            aliases = aliases,
                            per100 = Macros(
                                kcal = c.getDouble(c.getColumnIndexOrThrow("kcal")),
                                protein = c.getDouble(c.getColumnIndexOrThrow("protein")),
                                carbs = c.getDouble(c.getColumnIndexOrThrow("carbs")),
                                fat = c.getDouble(c.getColumnIndexOrThrow("fat")),
                                fiber = c.getDouble(c.getColumnIndexOrThrow("fiber"))
                            ),
                            unitName = c.getString(c.getColumnIndexOrThrow("unit_name")),
                            unitGrams = c.getDouble(c.getColumnIndexOrThrow("unit_grams"))
                        )
                    )
                }
            }
        }
        return foods to recipes
    }

    fun getAllDatesWithData(): List<String> {
        val set = sortedSetOf<String>(reverseOrder())
        readableDatabase.rawQuery("SELECT DISTINCT date_key FROM logged_meals", null).use { c ->
            while (c.moveToNext()) set.add(c.getString(0))
        }
        readableDatabase.rawQuery("SELECT DISTINCT date_key FROM water_logs WHERE total_ml > 0", null).use { c ->
            while (c.moveToNext()) set.add(c.getString(0))
        }
        return set.toList()
    }

    fun getAllMeals(): List<LoggedMeal> {
        val dates = getAllDatesWithData().sorted()
        return dates.flatMap { getMealsForDate(it) }
    }

    fun getSummaryForDate(dateKey: String): DailySummary {
        val meals = getMealsForDate(dateKey)
        val macros = meals.fold(Macros()) { acc, m -> acc + m.macros }
        return DailySummary(
            dateKey = dateKey,
            macros = macros,
            waterMl = getWaterMl(dateKey),
            mealCount = meals.size
        )
    }

    fun clearAllData() {
        writableDatabase.execSQL("DELETE FROM logged_ingredients")
        writableDatabase.execSQL("DELETE FROM logged_meals")
        writableDatabase.execSQL("DELETE FROM chat_messages")
        writableDatabase.execSQL("DELETE FROM water_logs")
    }
}
