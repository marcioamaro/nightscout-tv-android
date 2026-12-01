# Nightscout TV

An Android TV app that displays the latest Nightscout glucose reading and a compact floating window over other apps.

## Features

- Configure a Nightscout base URL and access token. Credentials are stored in the app's private preferences and sent in HTTP headers.
- Choose mg/dL or mmol/L and customize four glucose thresholds: critical low, low, high, and critical high.
- Set floating-window opacity and width/height. Text scales with the window.
- Preview the glucose threshold colors before saving.
- Diagnose common HTTP, DNS, timeout, TLS, and URL errors.
- Refresh readings every 60 seconds from `/api/v1/entries.json?count=2`.
- Show glucose, trend arrow, delta, and reading age in the floating window.
- Request Android's draw-over-other-apps permission when first needed. Designed for Android TV 11 and newer.

## Build

Requirements: JDK 17+, Android SDK Platform 35, Android Gradle Plugin 8.9.2/Gradle 8.11.1, and `adb`.

```bash
./gradlew assembleDebug
```

Install over USB or wireless ADB:

```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n app.nightscout.tv/.MainActivity
```

For wireless ADB, enable Developer options and Wireless debugging on the TV, pair using the pairing code shown on screen, then connect to the TV's ADB host and port.

## Nightscout setup

Enter only the Nightscout base URL, for example `https://my-nightscout.example`, without an API path. The app requests `/api/v1/entries.json`. A token is optional for public instances. The token is never added to the URL.

## Threshold colors

The default thresholds are 55/70/180/250 mg/dL. Values below the critical-low or above the critical-high threshold are red; low/high values are yellow; values within range are green. Thresholds are stored internally as mg/dL and converted when mmol/L is selected.

## License

No license has been added yet. All rights remain with the copyright holder unless a license is added.
