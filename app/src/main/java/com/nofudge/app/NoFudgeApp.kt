package com.nofudge.app

import android.app.Application
import com.nofudge.app.data.FoodCatalog
import com.nofudge.app.data.NoFudgeDatabase
import com.nofudge.app.data.SettingsStore

class NoFudgeApp : Application() {
    lateinit var db: NoFudgeDatabase
        private set
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var catalog: FoodCatalog
        private set

    override fun onCreate() {
        super.onCreate()
        db = NoFudgeDatabase(this)
        settingsStore = SettingsStore(this)
        val (customFoods, customRecipes) = db.loadCustomEntries()
        catalog = FoodCatalog.fromAssets(this, customFoods, customRecipes)
    }
}
