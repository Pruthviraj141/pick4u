# Call Assistant

An Android 10+ personal call assistant. Android Telecom handles calls and narrow allowlist matching. Audio import and the foreground microphone test use your own Groq key for transcription and summaries. Call records and optional transcripts stay in local SQLite storage. Backups are disabled.

## Install and verify

Download **CallAssistant-debug** from the successful **Build Android APK** workflow, extract `app-debug.apk`, and open it on the phone. Independent CI debug builds may use different signing keys. If Android reports a signature conflict, uninstalling the previous APK will erase its local settings and history.

1. In **Settings**, choose Call Assistant as the default phone app. Allow SIM verification and incoming call notifications when Android asks. The Phase 1 diagnostic starts off after updating. Keep it off during ordinary use.
2. In **Contacts**, add one test number. With permission from the caller, enable the diagnostic and check that the selected call connects, that an unselected call rings normally, and that disabled mode leaves both calls for manual answering. Try the selected call with the screen locked and after removing the app from Recents.
3. To test summaries, add a fresh Groq key and use **Test connection**. Import a recording you have permission to process, or record a short sample under **Microphone test**. Confirm the separate upload prompt. Check History and the summary notification. To attach audio to a saved call, open the call and use **Attach audio**.
4. Verify **View summary** opens the corresponding record and **Call back** opens the correct number in the dialpad. A call starts after you press the dial button.

Caller ID can be spoofed. The diagnostic connects a selected cellular call without recording or generating speech. The readiness screen separately reports caller audio and speech delivery. Neither has been verified on a physical device for this app, so unattended AI answering is unavailable. An installed TTS voice plays locally. Microphone tests sample foreground microphone input. [Android audio input documentation](https://developer.android.com/media/platform/sharing-audio-input)

Groq receives recordings and transcripts only after upload confirmation. Raw audio is temporary and is deleted after processing or when the app starts again after an interruption. Interrupted entries remain visible with an option to select the original audio again. The app uses the direct Groq API with no backend or signing secrets.

## Build and Phase 2 handover

Use Node 22, JDK 21, and the same Android SDK as the existing workflow. Run focused validation once.

```sh
npm ci
npm run build
npx --no-install cap sync android
cd android
./gradlew --no-daemon :app:processDebugMainManifest :app:testDebugUnitTest --tests 'com.pruthviraj.callassistant.*Test' :app:assembleDebug
```

After validation, commit the Phase 2 changes, push to the existing repository, and retrieve the `CallAssistant-debug` artifact from a successful Actions run. Verify audio import, private notifications and call behavior on an authorized Android phone. A successful compile does not verify both directions of cellular audio.
