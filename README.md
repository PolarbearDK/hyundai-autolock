# Ioniq Auto-Lock

Small Android app that locks a European Hyundai (Ioniq 5) when you walk away.
The car's own keyless system unlocks the doors when you approach but does not lock them when you leave.

How it works:

1. The phone's Bluetooth link to the car drops. Android Auto, wired or wireless, always rides on this link too.
2. A countdown starts (default 120 s), shown as a notification with **Cancel** and **Lock now** buttons.
3. If the car reconnects before the countdown ends (you were only restarting the car, for example), the lock is cancelled.
4. When the countdown ends, the app sends the same remote "lock doors" command as the Hyundai **Bluelink Europe** app. The command goes through Hyundai's cloud, so the car needs mobile coverage. It does not need Bluetooth.

No software runs in the car and no SmartThings is needed. Everything happens on the phone.

## Build & install

Requirements: the Android SDK (Android Studio). The bundled JBR works, because the project uses Gradle 9 and AGP 9.

```sh
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

You can also open the folder in Android Studio and press Run.

## Setup on the phone

1. **Sign in to Bluelink.** This opens Hyundai's own EU login page inside the app, so the captcha works.
   The app keeps only the resulting refresh token, never your password.
   - If the in-app login does not finish, use **…or paste a refresh token**. A token generated with the
     hyundai_kia_connect_api token tool (the one Home Assistant users use) works.
2. **Choose vehicle.**
3. **Choose the car's Bluetooth device.** Pick the entry for the car's head unit from the paired list.
4. **Set delay.**
5. **Allow running in background (battery).** Do this especially on Samsung phones. Also set
   *Settings → Apps → Ioniq Auto-Lock → Battery → Unrestricted*. Otherwise the OS may delay or kill the countdown.
6. Turn on **Auto-lock**.
7. Press **Lock the car now (test)** while the car is unlocked and check that it locks.
   Then try **Simulate disconnect** to see the countdown notification.

The log at the bottom of the screen shows every event (disconnect, cancel, lock result, errors).

## Notes & limitations

- **Unofficial API.** Hyundai has no public API. The endpoints, IDs and "Stamp" header in
  `app/src/main/java/app/ioniqlock/BluelinkClient.kt` follow the open-source
  `hyundai_kia_connect_api` project. If Hyundai changes their backend, that file is the one to update.
- **PIN.** Older Ioniq 5s lock without the Bluelink PIN. Newer ("CCS2") cars may need it. Set it only
  if the test lock fails.
- **Rate limits.** Bluelink limits the number of remote commands per day. One lock per trip is fine.
- **Edge case.** If you switch the car off and stay in it longer than the delay, it locks with you inside.
  You can still open the doors from the inside. Increase the delay if this bothers you.
- The refresh token is valid for months. When it expires, the lock fails with a notification. Sign in again.
