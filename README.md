# Call Assistant

Install `app-debug.apk` from **CallAssistant-debug** in GitHub Actions on an Android 10+ phone. Open the app, tap **Request approvals**, approve Android's default phone and permission dialogs, and select numbers from **Contacts**. If you decline the phone role, the setup screen lets you retry. Call history and callbacks are available under **History**.

Automatic answering stays off until the app has verified two-way cellular audio and a consent-capable transport. The current build handles calls manually. A debug APK signed with a different certificate may require uninstalling the older build. Uninstalling deletes local history and settings.

## Audio summaries

A build with Groq credentials can transcribe audio imported from the system picker or recorded with the foreground microphone test. Approve the upload before processing. Summaries and optional transcripts are saved locally, and notifications link to the saved record.

Public builds ship without bundled credentials. An update can still use a credential already stored securely by an older, signature compatible installation. To provision a personal APK, use a private repository, add fresh GitHub Actions secrets named `GROQ_API_KEY_FALLBACK_1` and optionally `GROQ_API_KEY_FALLBACK_2`, then dispatch **Build Android APK** with `provision_groq` enabled. Anyone with that APK can recover its bundled keys. Keep the APK private.

The existing workflow compiles the frontend and Android app, runs focused unit and Android 15 emulator checks, and uploads the APK after they pass. Emulator tests use simulated calls and do not verify physical SIM audio.
