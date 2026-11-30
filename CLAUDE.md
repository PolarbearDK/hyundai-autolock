# Auto-Lock for Hyundai

Android app (Kotlin, Jetpack Compose, no XML layouts) that locks a European Hyundai with Bluelink through
the Bluelink EU cloud after the phone's Bluetooth link to the car drops. There is a configurable delay,
and the lock is cancelled if the car reconnects. See README.md for user-facing setup.
Developed and tested on the user's Ioniq 5 (CCS2). Launcher label "Auto-Lock", package `app.hyundaiautolock`
(was `app.ioniqlock` until 2026-11-29).

The UI deliberately copies the user's other app "tid" (C:\Repo\tid): full-screen pages with ← back instead
of popups, a big round green ✓ save button at the bottom, radio rows for choices (the delay is a ‹ › stepper on the main screen instead). `Page`, `SaveButton` and
`RadioRow` in `Ui.kt` are copied from tid's `ui/Components.kt` and `ui/Pages.kt`.

## Build & run

- JDK: only Android Studio's bundled JBR (Java 25) is installed, which is why the project is on
  Gradle 9.6 + AGP 9.5.3 (built-in Kotlin, no `kotlin-android` plugin). Gradle 8.x fails on Java 25.
  The Compose compiler plugin (`org.jetbrains.kotlin.plugin.compose`) must match AGP's built-in Kotlin (2.2.10).
  - bash: `export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"`
  - `./gradlew assembleDebug` / `./gradlew installDebug`
- adb: `$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe` (not on PATH).
  - App state can be read with `adb shell run-as app.hyundaiautolock cat shared_prefs/autolock.xml`.
  - The in-app event log is the `log` key; `commands` is the JSON command history (main screen list).
    Don't print token or password keys.
- No Python on this machine. Use bash/sed/awk or the Edit tool.
- To preview SVG/HTML: headless Chrome, `chrome.exe --headless=new --screenshot=... file:///...`.

## Code map (app/src/main/java/app/hyundaiautolock)

- `Receivers.kt`: `BluetoothReceiver` (manifest-registered ACL_CONNECTED/DISCONNECTED, filtered by the
  car's MAC address) and `ActionReceiver` (Cancel / Lock now buttons on the notification).
- `LockScheduler.kt`: WorkManager unique work "lock-car" with an initial delay, plus the countdown and
  result notifications.
- `LockWorker.kt`: runs the lock through `DoorCommands` and retries on network errors. When the car refuses
  ("[Fail] Cannot lock doors…"), it appends a retry to the same unique work after 1 and then 2 more minutes.
- `DoorCommands.kt` names the refusal cause from `BluelinkClient.carStatus()` (GET ccs2/carstatus/latest,
  cached, doesn't wake the car): doors, `Body.Trunk.Open`, `Body.Hood.Open`, `DrivingReady`. The raw values
  are logged ("Car status (…)") because these field names come from upstream and are not yet verified on this car.
- `DoorCommands.kt`: sends lock/unlock, waits up to a minute for the car's answer
  (`BluelinkClient.awaitAction`, upstream `check_action_status`) and records it in the command history.
  Bluelink accepting a command only means the server took it, not that the car did it.
- `BluelinkClient.kt`: the Bluelink EU client (see below).
- `Prefs.kt`: SharedPreferences, including the command history. `SecretStore.kt` encrypts the password with
  an Android Keystore AES-GCM key.
- `MainActivity.kt`: `AppState` (makes Prefs observable for Compose) and screen navigation.
- `MainScreen.kt`: main screen (auto-lock switch, delay stepper, last 24 hours of commands) and the log page.
- `SetupPages.kt`: Setup page (numbered steps + Verify buttons) and one full page per step.
- `Ui.kt`: theme and the components shared with tid.

## Bluelink EU API (the fragile part)

Unofficial. `BluelinkClient.kt` is a port of github.com/Hyundai-Kia-Connect/hyundai_kia_connect_api,
master as of 2026-11. The relevant upstream files are `KiaUvoApiEU.py` (region 1), `cci_auth.py`,
`cci_fingerprint.py` and `ApiImplType1.py`. When something breaks, diff against those files.

- Hyundai's login server (WAF) blocks the old CCSP client id 6d477c38-… in the authorize step
  ("abusing request"). Login uses the OneApp client id 4f4953b5-… instead:
  1. authorize
  2. RSA-encrypted password POST to /auth/account/signin, which returns an auth code
  3. cci-api-eu /auth/v1/token
  4. /auth/v1/token-exchange?serviceType=CCS
  The CCS bearer token from step 4 works on prd.eu-ccapi.hyundai.com:8080.
- The CCI /auth/* POSTs need `X-Fingerprint`: HMAC-SHA256 with key = identity + brand key pieces,
  over identity + os-version + X-Timestamp + body with whitespace removed. Verified against upstream's
  live Hyundai vector (ts 1792000084084 gives df04e3da…). Errors 9035/9036/9037 mean the gate rejected
  the signature, usually because the key pieces rotated. Update them from `cci_fingerprint.py`.
- The user's car is **CCS2** (`ccuCCS2ProtocolSupport=1`). It locks via
  POST /api/v2/spa/vehicles/{id}/ccs2/control/door `{"command":"close"}`, using the PIN control token
  (PUT /api/v1/user/pin) as Authorization. Confirmed working on 2026-11-29.

## Git / workflow

- Main checkout: `C:\Repo\hyundai`, branch `main` (renamed from `master` on 2026-11-29; single branch, no dev). Orca sessions may run in a worktree under
  `C:\Users\philip.DSDEVELOPMENT\orca\workspaces\hyundai\`. Changes made there must be merged into
  `main` before Android Studio (opened on C:\Repo\hyundai) sees them. Say so explicitly.
- Commit only when asked.
- GitHub: `PolarbearDK/hyundai-autolock` (public). Release flow copied from tid: GitVersion 7
  (`GitVersion.yml`, GitHubFlow/v1) + `.github/workflows/build.yml`. A `v1.2.3` tag publishes a GitHub
  Release with the signed APK. versionName/versionCode come from `-PversionName`/`-PversionCode`.
- Release signing: keystore `C:\Users\philip.DSDEVELOPMENT\.android-keys\autolock-release.jks`, credentials
  `AUTOLOCK_*` in `~/.gradle/gradle.properties` and as repo secrets (`AUTOLOCK_KEYSTORE_BASE64` etc.).
  Never print them. Debug and release builds have different signatures: uninstall before switching.
