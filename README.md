# Ysella

A private AI companion for Android. One Kotlin activity with a WebView; the whole UI is `app/src/main/assets/index.html`, with a native bridge in `MainActivity.kt`.

**Version 1.2.5**

## Brain
Built-in model (Qwen2.5 0.5B or 1.5B, downloaded once), a model file you pick, Gemini or Groq. With no brain set, Ysella offers to download the starter model and answers your pending message when it is ready.

## Build
GitHub Actions runs `tools/fetch-sherpa.sh`, then builds a signed release APK (`app-release.apk`) with the fixed key in `app/ysella.keystore`. `versionCode` is the run number, so builds install over each other. Keep the repo private.

## Default assistant
Ysella can be chosen under Settings > Apps > Default apps > Digital assistant app. The power button or edge swipe then opens a voice sheet (`AssistActivity`, which loads `index.html?assist=1`). The sheet reuses the hands-free voice chat, and it only saves tasks, facts and notes back to the app.

## Moving to native, in stages
Each update moves one more piece from the WebView to Kotlin.
1. Done: the phone command engine (`Actions.kt`) and the Assistant abilities screen (`AbilitiesActivity.kt`).
2. Next: the chat screen, then Settings, then the voice sheet, keeping the same saved data throughout.

## Voice assistant
- The sheet keeps the conversation going: after each reply it listens again, and closes itself after a few quiet rounds. Say "stop", "cancel" or "goodbye" to end it.
- Names: the speech engine is given your contact and app names as hints, gets the other ways it heard the sentence, and contacts are matched by sound (`Contacts.kt`), so accents still work.
- Answers from the web (`Web.kt`): Wikipedia, DuckDuckGo instant answers, Google News headlines and Open-Meteo weather. Personal chat is never sent. Switch it off in Settings > Tools.
- Wake word (`WakeService.kt`): Android 13+ with the offline speech pack. It listens only while the phone is unlocked, and only through the on-device recogniser.
- Settings > Tools > Voice history keeps the voice sheet conversations on the phone.
- Native layers so far: phone commands, contact matching, web lookups, the wake word service and the abilities screen.


## Native chat (beta)
Settings > Appearance > Native chat (beta) draws the chat screen with Android views. The page still runs underneath as the brain (replies, memory, reminders, web lookups) and paints the animated background. Settings and tasks open as the page's own screens on top. Turn it off the same way.

## Fully native (alpha)
Settings > Appearance > Fully native (alpha) restarts the app into `NativeActivity`. The saved data, the brain
(routing, memory, reminders, web lookups, prompts, replies, summaries), every settings screen, the first-run
screens and the animated background are Kotlin. The page is not loaded. Only the voice sheet still uses it.
Turn the switch off in the same place to go back. Data is shared through `ysella_state`.
