# Live Subtitle

An Android app that listens to what the phone is playing, translates the speech with the Gemini API and shows it as a floating two-line subtitle in Bangla or English. Every session is kept in the history.

**[Download LiveSubtitle.apk](https://raw.githubusercontent.com/cybermusa/VideoStudio/downloads/LiveSubtitle.apk)** (Android 10 or newer). You need your own Gemini API key; it stays on the phone.

## Updates

The app looks for a new version when it is opened. **আপডেট করুন** downloads and installs it. On Android 12 and newer the phone normally asks nothing once the app is allowed to install apps.

To publish a version: raise `versionCode` and `versionName` in `app/build.gradle.kts`, then run

    scripts/release.sh "What changed"

It builds the signed APK and pushes it with `update.json` to the `downloads` branch, which is where the app looks.

## Building

    ./gradlew assembleRelease testReleaseUnitTest

The signing key is not in this repository. Put the keystore and `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) in the project folder to build a version that installs over the published one; without them the build uses your debug key.

The font is Hind Siliguri, under the SIL Open Font License (`FONT_LICENSE.txt`).
