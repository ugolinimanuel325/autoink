# AutoInk

A small handwriting app for Android tablets with a pen. It saves by itself and keeps one PDF up to date in Google Drive.

- The pen writes, its side button erases whole lines, fingers move and zoom, a resting hand is ignored.
- The lasso: circle handwriting to select it, drag it to move it, or cut, copy, paste (also on another page) and delete it.
- The paper has the whole screen. The tools hide when the pen touches the paper; a small button in the top right corner brings them back. Page and settings menus hold everything that is not needed while writing.
- Pages grow downwards without a limit. In the PDF a long page is split into A4 sheets.
- The PDF is written through the system file picker and the Drive app, so there is no own sign-in. Internet access is used only to look for a new version in this repository.

## Build

`AUTOINK_KEYS=<folder with key.jks and password.txt> ./build.sh` builds `AutoInk.apk`. The Ubuntu packages it needs are named in the script. The signing key is not in this repository.
`cd test && gradle test` runs the app in Robolectric (Android 14).

## Release

1. Raise `versionCode` and `versionName` in `AndroidManifest.xml` and build.
2. Run `./release.sh "What is new"`. It puts `AutoInk-<code>.apk` and `latest.txt` into `release/`.
3. Commit and push to `main`. The app finds the new version there.
