# Enough

Limits distracting apps and websites, on Android (`app/`) and Windows (`desktop/`). Research and design: `docs/PRODUCT.md`.

## Android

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

## Windows

Same rules, separate limits. The dashboards can be joined, see below.

- `Engine.cs`: every rule, a copy of `Engine.kt`. Change both. Tests are in `EngineTests.cs`.
- `Guard.cs`: finds what is in front, counts time and covers it. `Win.cs`: window calls and reading the address bar
  through UI Automation (Chrome, Edge, Brave; Firefox is written but untested). `Sound.cs`: is a program making sound.
- `Cover.cs`: the pause and block screens. `MainWindow.cs`, `EditWindow.cs`: the app itself.
- Data: `%LOCALAPPDATA%\Enough\state.json`. Errors: `errors.log` next to it.

Test: `dotnet test desktop/Enough.Tests`
Build: `dotnet publish desktop/Enough -c Release -r win-x64 -p:SelfContained=false -p:PublishSingleFile=true -p:DebugType=none -o desktop/publish`
Install: copy `Enough.exe` to `%LOCALAPPDATA%\Programs\Enough`. Needs the .NET 10 desktop runtime.
Try it without touching real data: `Enough.exe --data <folder>`

## Phone and PC together

Progress on both apps shows the time of both devices once they are linked: on the phone tap "Link my PC", then type
its 12-character code on the PC. Limits stay separate.

- `Devices.kt` / `Devices.cs`: the shared format, the sums and the encryption. Change both. One test message is in both test suites.
- `Link.kt`: the phone waits on TCP port 47823, only while linked, and answers only addresses on the home network.
- `Link.cs`: the PC connects once a minute and when something is opened on the PC, so Windows Firewall needs no new rule. It finds the phone by mDNS (`_enough._tcp`).
- What is sent: app and website names, minutes a day and an hour, how often each was opened, "not now" counts, last 30 days.
  AES-256-GCM, with a key made from the code. Nothing goes to the internet and there is no server.
