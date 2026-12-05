# Release and README rules

- Keep `versionName` in `app/build.gradle.kts`, the Git tag, and the APK asset version aligned. Increase `versionCode` for each app release.
- Release APK assets must be named `nightscout-tv-android-v<version>.apk`. The CI workflow verifies the tag against `versionName` and creates a version-named build artifact.
- For OTA compatibility, sign distributed APKs with the same persistent keystore used by installed versions. GitHub runner debug keys are temporary, so its artifact must not be used as an OTA release APK. Never commit or upload the keystore.
- Keep README links to downloads and the latest release pointed at the dynamic GitHub URL `https://github.com/marcioamaro/nightscout-tv-android/releases/latest`. Do not pin the README to a versioned APK download URL.
- Keep README release instructions generic so the versioned APK filename does not become stale. Update the changelog for each release.
