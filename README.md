# SludgeFree (NoFudge) — Indian Diet Chat Tracker (Android)

A native Android (**Kotlin + Jetpack Compose + Material 3**) chat-style diet journal that totals your macros from **verified Indian food tables** instead of letting an LLM guess numbers.

## Why SludgeFree?
- **No fudged macros:** Built directly on the **ICMR-NIN Indian Food Composition Tables (IFCT 2017)** — **542 official raw Indian foods** (plus **1** IFCT-derived besan entry), **42 standard pantry items** (curd/dahi, toned milk, oats, whey, bread, tofu, soya chunks, etc.), and **74 IFCT-backed Indian cooked dishes** (*Besan ka Chilla*, *Moong Dal Chilla*, *Dal Tadka*, *Rajma*, *Chole*, *Paneer Bhurji*, *Poha*, *Masala Dosa*, *Roti/Paratha*, etc.).
- **Upstream data audit fixes applied:**
  - IFCT edible oils & ghee (`T001`–`T014`) have `enerc=0` in the upstream CSV → sanitized to Atwater `kcal` (`900 kcal/100g` for ghee/oils).
  - `N001` (*Chicken, poultry, leg, skinless*) has a 2× energy error upstream → sanitized to `191.5 kcal/100g`.
- **Hybrid Chat Engine:**
  - **Offline by default:** Type natural Hinglish (*"2 besan ka chilla, 1 katori dahi"*, *"subah 100g paneer bhurji aur do roti"*, *"2 glass paani"*, *"ghee 1 tbsp kar do"*, *"undo"*, *"kitna protein bacha"*).
  - **Optional Gemini AI parser (BYO key):** Breaks messy Hinglish or meal photos into raw ingredients + gram weights (`POST https://generativelanguage.googleapis.com/v1/interactions`, `store: false`), with strict explicit-recipe decomposition, pooled-quantity preservation, qualifier-aware DB matching (`toned`/`skim` vs `whole` milk, `brown`/`white` bread, `boiled`/`raw` egg, `tomato` vs `potato`), and an oil-inflation sanity check. Unmatched ingredients are explicitly flagged **Est.** in amber.
- **Recurring Meal Memory & Quick Log:**
  - **Hybrid replay:** Gemini sees your saved custom recipes (`Saved`) and top repeated meals from the last 14 days (`Recent (14d)`), replaying exact stored ingredients by reference (with `servings` scaling) when unchanged and using the recipe list for inline tweaks (e.g. *"shake without honey"*).
  - **Bottom-right quick-log stack:** Shows up to 4 unlogged saved/repeated meals with a compact scrollable overflow window, auto-hides while typing/keyboard is open, collapses into a `+ Quick log` pill when scrolling/tapping the chat, and resets scroll position on collapse.
  - **Custom aliases & deduped saving:** **Save to Foods** disables and switches to `✓ Saved to Foods` to prevent duplicates. Saved items in **Foods → My Saved** support comma-separated aliases (multi-line editor with top-right clear icon) — the first alias takes display priority above the original name across Foods and quick-log chips.
- **Daily Controls & Polish:**
  - **Calendar date picker** by tapping the Chat header date label (`Today`, `Yesterday`, `d MMM`; future dates disabled) and a **Clear day** button (wipes only the selected day's chat/meals/water).
  - **Goal-aware surplus UI:** Persisted **Cut / Maintain / Bulk** target mode colors calorie overages red (Cut), amber (Maintain), or green `"surplus"` (Bulk).
  - **App-wide direct haptics:** Uses `Vibrator` / `VibrationEffect` (`VIBRATE` permission) independently of system touch feedback, silent while typing/scrolling chat, with **Settings → Haptics** On/Off toggle and **Light / Medium / Strong** live-preview tiers.
  - **Accuracy & privacy:** Expandable ingredient editor (`-10g / +10g`), inline oil/ghee stepper, portion multipliers (`0.5× / 1.5× / 2×`), 7-day Canvas charts, CSV/JSON share export, light/dark mode, and `allowBackup="false"` so logs and API key stay local.

## Build & Install

Requires Gradle `8.11.1`, AGP `8.7.3`, JDK 17/21, and Android SDK 35. The `debug` build uses `applicationIdSuffix = ".debug"` (`SludgeFree Debug`) so it installs cleanly side-by-side with the release app.

```bash
# Run unit tests + build debug APK
gradle testDebugUnitTest assembleDebug

# Install onto a connected phone or emulator
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Prebuilt debug APK output: `app/build/outputs/apk/debug/app-debug.apk`
