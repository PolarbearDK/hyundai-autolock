# Ioniq Auto-Lock

Android app (Kotlin, no Compose, no XML layouts) that locks a European Hyundai Ioniq 5 through the
Bluelink EU cloud after the phone's Bluetooth link to the car drops. There is a configurable delay,
and the lock is cancelled if the car reconnects. See README.md for user-facing setup.

## Build & run

- JDK: only Android Studio's bundled JBR (Java 25) is installed, which is why the project is on
  Gradle 9.6 + AGP 9.5.3 (built-in Kotlin, no `kotlin-android` plugin). Gradle 8.x fails on Java 25.
  - bash: `export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"`
  - `./gradlew assembleDebug` / `./gradlew installDebug`
- adb: `$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe` (not on PATH).
  - App state can be read with `adb shell run-as app.ioniqlock cat shared_prefs/ioniqlock.xml`.
  - The in-app event log is the `log` key. Don't print token or password keys.
- No Python on this machine. Use bash/sed/awk or the Edit tool.
- To preview SVG/HTML: headless Chrome, `chrome.exe --headless=new --screenshot=... file:///...`.

## Code map (app/src/main/java/app/ioniqlock)

- `Receivers.kt`: `BluetoothReceiver` (manifest-registered ACL_CONNECTED/DISCONNECTED, filtered by the
  car's MAC address) and `ActionReceiver` (Cancel / Lock now buttons on the notification).
- `LockScheduler.kt`: WorkManager unique work "lock-car" with an initial delay, plus the countdown and
  result notifications.
- `LockWorker.kt`: calls `BluelinkClient.lockDoors()` and retries on network errors.
- `BluelinkClient.kt`: the Bluelink EU client (see below).
- `Prefs.kt`: SharedPreferences. `SecretStore.kt` encrypts the password with an Android Keystore AES-GCM key.
- `MainActivity.kt`: settings screen built in code.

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

- Main checkout: `C:\Repo\hyundai`, branch `master`. Orca sessions may run in a worktree under
  `C:\Users\philip.DSDEVELOPMENT\orca\workspaces\hyundai\`. Changes made there must be merged into
  `master` before Android Studio (opened on C:\Repo\hyundai) sees them. Say so explicitly.
- Commit only when asked.
