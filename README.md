# Auto-Lock for Hyundai

Small Android app that locks a European Hyundai with Bluelink when you walk away. Developed on an Ioniq 5.
The car's own keyless system unlocks the doors when you approach but does not lock them when you leave.

How it works:

1. The phone's Bluetooth link to the car drops. Android Auto, wired or wireless, always rides on this link too.
2. A countdown starts (default 120 s), shown as a notification with **Cancel** and **Lock now** buttons.
3. If the car reconnects before the countdown ends (you were only restarting the car, for example), the lock is cancelled.
4. When the countdown ends, the app sends the same remote "lock doors" command as the Hyundai **Bluelink Europe** app. The command goes through Hyundai's cloud, so the car needs mobile coverage. It does not need Bluetooth.
5. If the car refuses to lock (a door, the tailgate or the bonnet is open, or the car is still on), the app
   reads the car's last reported status to say why, and tries again after 1 and 3 minutes. Reconnecting
   cancels the retries. Only the last failure gives a "Could not lock car" notification.

No software runs in the car and no SmartThings is needed. Everything happens on the phone.

## Install a release

Download the APK from the repository's GitHub Releases page on the phone and open it. Android asks to allow
installing from your browser or Files app. Updates install the same way and keep your settings.

## Build & install

Requirements: the Android SDK (Android Studio). The bundled JBR works, because the project uses Gradle 9 and AGP 9.

```sh
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

You can also open the folder in Android Studio and press Run.

## Releases

Version numbers come from git tags via [GitVersion](https://gitversion.net) (`GitVersion.yml`).
GitHub Actions (`.github/workflows/build.yml`) builds a signed APK on every push to `main`:

- Tag a commit on `main` as `v1.2.3` and push the tag. That build is version 1.2.3 and is published as a
  GitHub Release with the APK attached.
- Commits after the tag build as `1.2.4-N`, a test build, downloadable from the workflow run.
- `versionCode` is major×10000 + minor×100 + patch, so every release can install over the previous one.

```sh
git tag v0.1.0
git push origin v0.1.0
```

Local builds are version `0.0.0-local`. The release signing key lives outside the repo; see
`app/build.gradle.kts`. A debug build has a different signature from a release build, so switching
between them on the phone means uninstalling first, which clears the app's settings.

## Setup on the phone

Setup opens by itself on first launch, and later from the cog at the top right.

1. **Sign in to Bluelink** with the email and password of your Hyundai account.
   The password is encrypted with an Android Keystore key and stored only on the phone.
   The app needs it to sign in again when its session can no longer be refreshed.
2. **Choose vehicle.**
3. **Bluelink PIN.** Only shown for newer ("CCS2") cars, which need it to lock.
4. **Choose the car's Bluetooth device.** Pick the entry for the car's head unit from the paired list.
5. **Allow running in background (battery).** Do this especially on Samsung phones. Also set
   *Settings → Apps → Auto-Lock → Battery → Unrestricted*. Otherwise the OS may delay or kill the countdown.
6. Under **Verify**, press **Lock the car now** while the car is unlocked and check that it locks.
   Then try **Simulate disconnect** to see the countdown notification.
7. On the main screen, turn on **Auto-lock** and set **Lock after** with ‹ › (30 s to 10 minutes, default 2).

The main screen lists the lock and unlock commands of the last 24 hours, with ✓ when the car confirmed
the command and ✗ when it failed. The list icon at the top opens the detailed log (disconnects, cancels,
errors).

## Notes & limitations

- **Unofficial API.** Hyundai has no public API. `app/src/main/java/app/hyundaiautolock/BluelinkClient.kt` is a port of
  the open-source `hyundai_kia_connect_api` project (master as of 2026-11): `KiaUvoApiEU.py`, `cci_auth.py`,
  `cci_fingerprint.py` and `ApiImplType1.py`.
  - Hyundai blocked the old browser login (an "abusing request" error), so the app signs in the way Hyundai's
    newer app does.
  - The login token requests must carry an HMAC signature (`X-Fingerprint`). The signing keys change with new
    releases of Hyundai's app. An error that mentions "fingerprint rejected" means the constants need updating
    from `cci_fingerprint.py`.
- **PIN.** Older Ioniq 5s lock without the Bluelink PIN. Newer ("CCS2") cars need it, and the app says so if
  it is missing.
- **Rate limits.** Bluelink limits the number of remote commands per day. One lock per trip is fine.
- **Edge case.** If you switch the car off and stay in it longer than the delay, it locks with you inside.
  You can still open the doors from the inside. Increase the delay if this bothers you.
- If the app can't sign in again on its own (for example after you change your password), the lock fails
  with a notification. Sign in again in the app.
