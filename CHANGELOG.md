# Changelog

## v1.4.33

### Glucose delta

- Compare the last two distinct glucose sample times even when recent entries are duplicated or mixed with other data.
- Keep the previous sample through partial refreshes and settings changes. Equal readings show 0 mg/dL or 0.0 mmol/L.
- Keep the dash when no reliable comparison is available.

## v1.4.32

### Bug fixes and improvements

- Keep the floating window and Nightscout refreshes active when Android closes the settings screen.
- Show a stale warning and reading age when glucose expires, even when the age display is disabled.
- Stop the floating window service when the window is closed.

## v1.4.31

### Bug fixes and improvements

- Read IOB, COB, pump details, uploader battery, and forecasts from their documented Nightscout sources, preserving independent timestamps and valid zero values.
- Refresh glucose independently of device status and GitHub update checks, without accumulating requests.
- Distinguish unavailable or invalid glucose and optional device data from legitimate reported values.

## v1.4.30

### Improvements

- Round reading age to the nearest minute using the M5 Nightscout monitor's method.

## v1.4.29

### Improvements

- Calculate the delta from the two latest numeric readings when they are no more than 10 minutes apart, matching GlucoKeeper.

## v1.4.28

### Bug fixes

- Check GitHub's release feed instead of its rate-limited releases API when looking for updates.

## v1.4.27

### Improvements

- Use the delta calculated by Nightscout and remove the local delta-period setting.
- Round the displayed reading age to the nearest minute to match Nightscout more closely.

## v1.4.26

### Improvements

- Show the glucose delta followed by its unit, without the delta symbol or configured time period.

## v1.4.25

### Improvements

- Show the glucose unit and delta on separate lines in the reading details.

## v1.4.24

### Improvements

- Add a configurable glucose delta period from 5 to 60 minutes, using 5 minutes by default and matching readings by timestamp.

## v1.4.23

### Improvements

- Show LOW below 40 mg/dL and HIGH above 399 mg/dL instead of the numeric glucose reading.
- Hide the trend arrow while LOW or HIGH is displayed.

## v1.4.22

### Improvements

- Keep only the Uploader Batt. option and remove duplicate bridge and receiver battery display items.

## v1.4.21

### Bug fixes

- Use the Nightscout field names `uploaderBattery`, `bridgeBattery`, and `receiverBattery` for battery options and displayed values; read bridge and receiver values separately from the same record.

## v1.4.20

### Improvements

- Make the floating-window trend arrow thicker and easier to see.
- Add Close floating window and Open floating window buttons beside Close settings.

## v1.4.19

### Improvements

- Add controls to close or reopen the floating window from settings.

## v1.4.18

### Improvements

- Add separate optional display items for the smartphone uploader battery and Bubble / Libre bridge battery.
- Read the Bubble / Libre bridge value from xDrip+ bridge battery uploads in Nightscout device status.

## v1.4.17

### Bug fixes

- Apply optional floating-window display settings after saving, once the recreated window is attached.
- Open the floating window when the app starts by default; the setting can be turned off.

## v1.4.16

### Bug fixes

- Refresh and resize the floating window immediately after saving settings.

## v1.4.15

### Improvements

- Add a configurable equal margin between floating-window content and all four borders.
- Include the selected margin in the automatically calculated window dimensions.

## v1.4.14

### Improvements

- Replace the floating-window width control with a floating glucose and trend font-size control.
- Resize the floating window to the reading, trend arrow, and enabled details with no internal padding.

## v1.4.13

### Bug fixes

- Respect the selected details font size and trim the floating window to its content without internal padding.
- Set the minimum floating-window width to 30 dp and wrap details at the selected width.
- Recalculate the floating window after data changes and when settings are saved; cap long content to the screen and allow scrolling.

## v1.4.12

### Improvements

- Add optional IOB, COB, last loop update, uploader and pump battery, pump reservoir, basal rate, pump state, and glucose forecast details to the floating window.
- Automatically size the floating window's height to fit enabled details and keep a width control in settings.
- Prevent multiple floating-window instances from being attached at the same time.

## v1.4.11

### Improvements

- Add an **Open on startup** setting to launch Nightscout TV automatically when Android TV starts.

## v1.4.10

### Improvements

- Adjust floating-window width and height in 5 dp increments.
- Add standard, borderless, and text-only floating-window styles.

## v1.4.9

### Improvements

- Allow setting the floating window's glucose delta and reading age font size from 1 to 20 dp.
- Reduce extra space around floating-window text and trim detail text when it exceeds the available space.

## v1.4.8

### Improvements

- Add a font size control for the floating window's glucose delta and reading age.

## v1.4.7

### Improvements

- Refresh the Android TV launcher banner with the updated Nightscout TV artwork while retaining the round smartphone launcher icon.

## v1.4.6

### Improvements

- Restructure the settings screen into five numbered sections to clarify configuration hierarchy and improve navigation with an Android TV remote.
- Relocate version and update controls, author details, and repository and donation QR codes to the final settings section.
- Add a 320 × 180 Android TV home-screen banner and reference it from the application and launcher activity metadata; retain the existing round launcher icon.

## v1.4.5

### Bug fixes

- Standardize release APK filenames to include the same version as the app and release tag.

## v1.4.4

### Bug fixes

- Close any existing floating window and open exactly one window with the saved position and size whenever settings are saved.
- Keep the configuration screen open while the floating window restarts; request overlay permission if it is not enabled.

## v1.4.3

### Bug fixes

- Apply the selected window size and corner position to an open floating window when settings are saved.
- Show an error if Android cannot update the open floating window.

## v1.4.2

### Bug fixes

- Remove the inset from corner placement so the floating window sits flush against the screen edges, regardless of its size.

## v1.4.1

### Improvements

- Add scannable QR codes for the project repository and donation page.
- Show the full `buymeacoffee.com/marcioamaro` address and an English donation message.

### Bug fixes

- Keep the complete donation address visible as a fallback when a QR code cannot be scanned.

## v1.4.0

- Check GitHub for the latest release when the configuration screen opens.
- Show the installed version and the latest available version.
- Download and install APK updates from the configuration screen.
- Use Android's package installer, which asks the user to allow installs from Nightscout TV and confirm installation.
- Add the author's name, project repository, and Buy Me a Coffee support link to settings.

## v1.3.0

- Add floating-window placement options for all four screen corners.
- Add a free-position mode that lets the window be dragged around the screen.
- Keep corner placement anchored with a consistent margin when the window is resized.

## v1.2.0

- Add preset themes and custom background and reading colors.
- Allow refresh intervals of 1, 2, 5, or 10 minutes.
- Set the timeout for changing stale readings to a red, bold `---`.
- Choose whether the floating window shows the trend arrow, units, glucose delta, and reading age.
- Validate Nightscout URLs and reject invalid or out-of-order glucose thresholds before saving.
- Hide the trend arrow and glucose delta while a reading is stale.
- Improve configuration navigation and focus contrast for TV remotes.
- Add the full configuration screen screenshot to the README.

Built as a debug APK for direct ADB installation.
