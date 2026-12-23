# NoFudge — Indian Diet Chat Tracker (Android)

A native Android (**Kotlin + Jetpack Compose + Material 3**) chat-style diet journal that totals your macros from **verified Indian food tables** instead of letting an LLM guess numbers.

## Why NoFudge?
- **No fudged macros:** Built directly on the **ICMR-NIN Indian Food Composition Tables (IFCT 2017)** — **542 official raw Indian foods** (plus **1** IFCT-derived besan entry), **42 standard pantry items** (curd/dahi, toned milk, oats, whey, bread, tofu, soya chunks, etc.), and **74 IFCT-backed Indian cooked dishes** (*Besan ka Chilla*, *Moong Dal Chilla*, *Dal Tadka*, *Rajma*, *Chole*, *Paneer Bhurji*, *Poha*, *Masala Dosa*, *Roti/Paratha*, etc.).
- **Upstream data audit fixes applied:**
  - IFCT edible oils & ghee (`T001`–`T014`) have `enerc=0` in the upstream CSV → sanitized to Atwater `kcal` (`900 kcal/100g` for ghee/oils).
  - `N001` (*Chicken, poultry, leg, skinless*) has a 2× energy error upstream → sanitized to `191.5 kcal/100g`.
- **Hybrid Chat Engine:**
  - **Offline by default:** Type natural Hinglish (*"2 besan ka chilla, 1 katori dahi"*, *"subah 100g paneer bhurji aur do roti"*, *"2 glass paani"*, *"ghee 1 tbsp kar do"*, *"undo"*, *"kitna protein bacha"*).
  - **Optional Gemini AI parser (BYO key):** Only breaks messy Hinglish or meal photos into raw ingredients + gram weights (`POST https://generativelanguage.googleapis.com/v1/interactions`, `store: false`). Every ingredient is immediately matched against the local IFCT 2017 / Pantry DB first; unmatched ingredients are explicitly flagged **AI Est.** in amber.
- **Accuracy Controls:** Expandable ingredient editor (`-10g / +10g`), inline **Oil/Ghee slider**, portion multipliers (`0.5× / 1.5× / 2×`), save-as-custom-food, 7-day Canvas charts, CSV/JSON share export, light/dark mode, and `allowBackup="false"` so your logs and API key stay local.

## Build & Install

Open `NoFudge` in **Android Studio** (or build via Gradle `8.11.1`, AGP `8.7.3`, JDK 17/21, Android SDK 35):

```powershell
# Run unit tests + build debug APK
gradle testDebugUnitTest assembleDebug

# Install onto a connected phone or emulator
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Prebuilt debug APK: `app\build\outputs\apk\debug\app-debug.apk`
