<div align="center">
  <img src="app/src/main/res/mipmap-nodpi/ic_launcher.png" width="190" alt="Nightscout TV app icon" />
  <h1>Nightscout TV</h1>
  <p><strong>Live glucose readings on your Android TV.</strong></p>
  <p>
    <a href="https://github.com/marcioamaro/nightscout-tv-android/releases/latest"><img src="https://img.shields.io/github/v/release/marcioamaro/nightscout-tv-android?label=latest%20release" alt="Latest release" /></a>
    <a href="https://github.com/marcioamaro/nightscout-tv-android/releases/latest"><img src="https://img.shields.io/badge/Download-Android%20APK-3DDC84?logo=android&logoColor=white" alt="Download latest APK" /></a>
    <img src="https://img.shields.io/badge/Platform-Android%20TV-4285F4?logo=androidtv&logoColor=white" alt="Android TV" />
  </p>
</div>

---

Nightscout TV displays your latest glucose reading full screen or in a compact floating window over other apps. The interface is in English and is designed for Android TV, including Android TV 11.

Nightscout TV is an independent project and is not officially affiliated with, endorsed by, or connected to Nightscout.

## App screenshots

Real example of the floating glucose window displayed over another Android TV app (top-right corner):

![Real example of the Nightscout TV floating window over another Android TV app](tv-floating-window.png)

Real screen capture of the Nightscout TV v1.4.6 settings page on Android TV. Live glucose values are redacted:

![Real Nightscout TV v1.4.6 settings screen capture with live glucose values redacted](tv-configurations-1.4.6.png)

## Download

**[Download the latest Nightscout TV APK](https://github.com/marcioamaro/nightscout-tv-android/releases/latest)** from GitHub Releases. The APK filename includes its version number.

Install with ADB:

Replace `X.Y.Z` with the version in the downloaded APK filename:

```bash
adb install -r /path/to/nightscout-tv-android-vX.Y.Z.apk
adb shell am start -n app.nightscout.tv/.MainActivity
```

To install wirelessly, connect ADB to the TV first. Enable Developer options and Wireless debugging on the TV, pair using its pairing code, then run `adb connect TV_IP:PORT`.

## Features

- Full-screen glucose reading with trend arrow, delta, and reading age.
- Compact floating glucose window that stays over other TV apps.
- Adjustable floating glucose and trend font size, equal margin on all four sides, and opacity. The window resizes to fit the selected fonts, margin, and enabled details.
- Place the floating window flush against any screen corner or drag it freely; corner placement stays anchored when resized.
- Saving settings opens a single floating window with the saved size and position.
- Organize configuration options into five numbered sections for navigation with an Android TV remote.
- Place app version and update controls, author details, and repository and donation QR codes in the final settings section.
- Show a dedicated banner for Nightscout TV on the Android TV home screen.
- Optionally open Nightscout TV automatically when Android TV starts.
- OTA updates: check GitHub for new releases from the settings screen, download the APK, and install it with Android's package installer.
- Scan QR codes in settings to open the project repository or donation page.
- Choose **mg/dL** or **mmol/L**.
- Customize critical-low, low, high, and critical-high thresholds, with color preview.
- Choose preset themes or customize background and reading colors.
- Choose the refresh interval and when stale readings change to a red `---`.
- Calculate the glucose delta from the two latest distinct reading times up to 10 minutes apart. Equal readings show 0 (0.0 mmol/L). A dash means the change is unavailable.
- Choose which details appear in the floating window.
- Optionally display reported IOB, COB, last loop update, uploader and pump batteries, pump reservoir, confirmed temporary basal, pump state, and glucose forecast. Values are selected independently by source and measurement time. Device status is refreshed separately from glucose when these fields are enabled; unavailable or expired values show an em dash. The app does not calculate insulin doses or estimate missing IOB/COB.
- Automatically fit the floating-window height to its enabled details; adjust its width in settings.
- Validate the Nightscout URL and glucose thresholds before saving.
- Connection diagnostics for common URL, HTTP, DNS, timeout, and TLS errors.
- Configurable automatic refresh every 1, 2, 5, or 10 minutes from Nightscout API v1.
- Nightscout URL and token fields can be hidden after saving and reopened when needed.

The floating window runs in a foreground service so closing the settings screen keeps the window and its refresh schedule active. Select **Close floating window** to stop it. If glucose expires, the window shows a red `---`, a stale warning and the reading age even when age is hidden. A fresh reading clears that warning.

The floating window uses Android's draw-over-other-apps permission. It is an overlay for Android TV, rather than Android's native phone-style Picture-in-Picture mode.

When an update is available, Android may ask you to allow installs from Nightscout TV and confirm the installation.

## Set up Nightscout

1. Open **Configure access** and enter the base URL of your Nightscout site, such as `https://my-nightscout.example`.
2. Enter an access token if your site requires one. The token is sent in request headers and is not added to the URL.
3. Choose units, glucose thresholds, theme, refresh interval, stale-reading timeout, and floating-window contents and dimensions.
4. Optionally select **Open on startup** to launch the app automatically when Android TV starts.
5. Choose a floating-window position, select **Save changes**, then **Open floating window**. Allow the overlay permission when Android asks.

Use the site base URL only; do not add `/api/v1/entries.json`. The app requests recent entries from `/api/v1/entries.json` and uses their timestamps for the delta calculation.

Default thresholds are 55 / 70 / 180 / 250 mg/dL. Readings below the critical-low or above the critical-high threshold are red; low and high readings are yellow; readings between the low and high limits are green.

## Build from source

Requirements: JDK 17+, Android SDK Platform 35, and the included Gradle wrapper.

```bash
./gradlew assembleDebug
```

The APK is created at `app/build/outputs/apk/debug/app-debug.apk`. For a connected TV or Android device:

```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Publishing an OTA release

Set `versionName` and increment `versionCode` in `app/build.gradle.kts`, then push a matching tag such as `vX.Y.Z`. CI verifies that the tag matches the app version and builds a version-named artifact. Its debug signing key is generated on the runner, so do not use that artifact for OTA updates. Build the release APK with the same keystore used by installed versions, name it `nightscout-tv-android-vX.Y.Z.apk`, and attach it to the GitHub release for that tag. Keep the keystore out of the repository and GitHub releases.

## Project details

- Author: Marcio Amaro
- Project repository: [github.com/marcioamaro/nightscout-tv-android](https://github.com/marcioamaro/nightscout-tv-android)
- Enjoying Nightscout TV? [Make a donation to support future improvements](https://buymeacoffee.com/marcioamaro): `buymeacoffee.com/marcioamaro`
- Application ID: `app.nightscout.tv`
- Minimum Android version: Android 8.0 (API 26)
- Target SDK: 35
- Latest release: [GitHub Releases](https://github.com/marcioamaro/nightscout-tv-android/releases/latest)

## License

No open-source license is currently provided. All rights remain with the copyright holder.
