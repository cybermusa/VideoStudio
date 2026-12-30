# Live Subtitle

An Android app that listens to what the phone is playing, translates the speech with the Gemini API and shows it as a floating two-line subtitle in Bangla or English. Every session is kept in the history.

**[Download LiveSubtitle.apk](https://raw.githubusercontent.com/cybermusa/VideoStudio/downloads/LiveSubtitle.apk)** (Android 10 or newer). You need your own Gemini API key; it stays on the phone.

## Browser extension (PC)

The same subtitle over videos in Chrome, Edge and Brave (116 or newer). It listens to the tab itself, so there is no screen sharing and headphones work.

**[Download LiveSubtitle-Extension.zip](https://raw.githubusercontent.com/cybermusa/VideoStudio/downloads/LiveSubtitle-Extension.zip)**

1. Unzip it into a folder you will keep.
2. Open `chrome://extensions` (`edge://extensions`, `brave://extensions`) and turn on **Developer mode**.
3. **Load unpacked**, and choose the `LiveSubtitle-Extension` folder.
4. Open the settings of the extension and enter your Gemini API key.
5. On the page with the video, click the icon and the big button, or press Alt+Shift+L.

To update, put the new files over the old ones in the same folder and press the reload button in the settings. Code and tests are in `extension/`; `cd extension/test && npm install && npm test` runs them (needs ffmpeg and Playwright's Chromium). To publish, raise the version in `extension/manifest.json` and run `scripts/release-extension.sh "What changed"`.

## Updates

The app looks for a new version when it is opened. **আপডেট করুন** downloads and installs it. On Android 12 and newer the phone normally asks nothing once the app is allowed to install apps.

To publish a version: raise `versionCode` and `versionName` in `app/build.gradle.kts`, then run

    scripts/release.sh "What changed"

It builds the signed APK and pushes it with `update.json` to the `downloads` branch, which is where the app looks.

## Building

    ./gradlew assembleRelease testReleaseUnitTest

The signing key is not in this repository. Put the keystore and `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) in the project folder to build a version that installs over the published one; without them the build uses your debug key.

The font is Hind Siliguri, under the SIL Open Font License (`FONT_LICENSE.txt`).
