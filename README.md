# Ysella

A private AI companion for Android. One Kotlin activity with a WebView; the whole UI is `app/src/main/assets/index.html`, with a native bridge in `MainActivity.kt`.

**Version 1.0**

## Brain
Built-in model (Qwen2.5 0.5B or 1.5B, downloaded once), a model file you pick, Gemini or Groq. With no brain set, Ysella offers to download the starter model and answers your pending message when it is ready.

## Build
GitHub Actions runs `tools/fetch-sherpa.sh`, then builds a signed release APK (`app-release.apk`) with the fixed key in `app/mira.keystore`. `versionCode` is the run number + 100, so builds install over each other. Keep the repo private.

## Default assistant
Ysella can be chosen under Settings > Apps > Default apps > Digital assistant app. The power button or edge swipe then opens a voice sheet (`AssistActivity`, which loads `index.html?assist=1`). The sheet reuses the hands-free voice chat, and it only saves tasks, facts and notes back to the app.

## Moving to native, in stages
Each update moves one more piece from the WebView to Kotlin.
1. Done: the phone command engine (`Actions.kt`) and the Assistant abilities screen (`AbilitiesActivity.kt`).
2. Next: the chat screen, then Settings, then the voice sheet, keeping the same saved data throughout.
