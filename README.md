# Anki Gate

An intentionally plain Android home app. Make it the default Home app and it shows after unlock, requiring one **real AnkiDroid review** from the selected deck before displaying its completed state. It never copies, changes, or syncs Anki data: it reads AnkiDroid's published card/deck provider, opens AnkiDroid's reviewer, and checks that its recorded review count increased.

## Setup on a phone

1. Install AnkiDroid and finish its first-run collection setup.
2. Install Anki Gate, tap **Allow AnkiDroid deck access**, and grant Android's permission dialog.
3. Load decks, choose one, then make Anki Gate the default Home app.
4. Lock and unlock the phone. Anki Gate opens as Home and sends you to the selected deck's genuine AnkiDroid reviewer.

This is ordinary-Android enforcement: a user can still escape through system Settings or change their launcher. Strong, non-bypassable enforcement requires a device-owner deployment, which is deliberately not part of this APK.

## Build

Install Android SDK Platform 35 and Build Tools 35.0.0, set `ANDROID_HOME`, then run `./gradlew testDebugUnitTest assembleDebug`.
