# Enough

Android app that limits distracting apps and websites. Research and design: `docs/PRODUCT.md`.

- `Engine.kt`: every rule, pure Kotlin. Tests are in `EngineTest.kt`.
- `GuardService.kt`: accessibility service that sees what is open, counts time and shows the cover.
- `Overlay.kt`: the pause and block screens.
- `Store.kt`, `State.kt`: one JSON file on the phone.
- `Insights.kt`: findings, the AI report and the CSV. Pure Kotlin, tests in `InsightsTest.kt`.
- `Catalog.kt`: known apps with their websites, and browser address-bar ids.

Build and test: `./gradlew testDebugUnitTest assembleDebug`
Install: `adb install -r app/build/outputs/apk/debug/app-debug.apk`

Testing notes: `uiautomator dump` switches accessibility services off while it runs, so use screenshots when
testing the covers. `am force-stop` also switches the service off.
