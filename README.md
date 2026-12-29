# AutoInk

A small handwriting app for Android tablets with a pen. It saves by itself and keeps one PDF up to date in Google Drive.

![A note](design/paper.png) ![The desk](design/desk.png)

- The pen writes, its side button erases whole lines, fingers move and zoom, a resting hand is ignored.
- Four pens and a yellow highlighter that always lies under the writing.
- The lasso: circle handwriting to select it, drag it with pen or finger, pull its corner to resize it, or cut, copy, paste (also into another note) and delete it.
- The paper has the whole screen and grows downwards without a limit. All tools stay in one short bar, one tap away.
- The desk shows all notes with a picture of their writing, sorted into folders. Hold a folder to rename or remove it. Every note keeps the date it was made and the last change by itself.
- One PDF holds all notes, the one changed last first. A long note is split into A4 sheets, and a grey line on every sheet names the note, the date it was made and its last change. The last sheet lists all notes.
- Claude can write on the pages, in violet, next to the handwriting. See [answers](answers/README.md).
- The PDF is written through the system file picker and the Drive app, so there is no own sign-in. Internet access is used only to look for a new version in this repository and, once connected, to ask your own Google script for answers.

**What the app should look and feel like stands in [DESIGN.md](DESIGN.md). Read it before you change anything that can be seen or touched.**

The letters of Claude's hand come from the Hershey fonts, made by Dr. A. V. Hershey at the U.S. National Bureau of Standards (`tools/hand.py`).

## Build

`AUTOINK_KEYS=<folder with key.jks and password.txt> ./build.sh` builds `AutoInk.apk`. The Ubuntu packages it needs are named in the script. The signing key is not in this repository.
`cd test && gradle test` runs the app in Robolectric (Android 14).

## Release

1. Go through the list at the end of [DESIGN.md](DESIGN.md).
1. Raise `versionCode` and `versionName` in `AndroidManifest.xml` and build.
1. Run `./release.sh "What is new"`. It puts `AutoInk-<code>.apk` and `latest.txt` into `release/`.
1. Commit and push to `main`. The app finds the new version there.
