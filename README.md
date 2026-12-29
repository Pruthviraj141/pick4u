# Call Assistant

An Android 10+ default phone app for selectively answering cellular voice calls from specific numbers. Auto-answer starts off. When enabled, only exact normalized numbers with an enabled entry are eligible. The app stores settings and up to 50 masked events on the phone.

## APK

Open **Actions → Build Android APK → the successful run → CallAssistant-debug**. Extract the artifact and install `app-debug.apk` on the phone. Android may ask you to allow APK installation for the app opening the file. Independent Actions runs can use different debug signing keys. If Android reports a signature conflict, uninstall the previous APK first. Uninstalling clears the local allowlist and settings.

The workflow runs on pushes to `main` and can also be run manually. Keep its branch filter aligned with the repository’s default branch. Local build and test commands require Node.js 22.12+, JDK 21, Android platform 36, and build tools 35.0.0.

```sh
npm ci
npm run build
npx --no-install cap sync android
cd android
./gradlew --no-daemon :app:processDebugMainManifest :app:testDebugUnitTest --tests 'com.pruthviraj.callassistant.*Test' :app:assembleDebug
```

## Physical phone acceptance

1. Install the APK on a phone with an active SIM. In **Assistant**, grant the default phone role and confirm SIM verification and incoming call notifications are available. Enable full-screen call alerts if Android offers that setting.
2. In **Numbers**, add one test phone's number manually or from the contact-number picker. With a multi-number contact, select one specific number and verify only that number is listed.
3. Enable the assistant with **Instant** selected. Call from the selected phone. Verify the call connects and Activity shows both the request and the later **Call became active** event.
4. Call once from an unselected number. Verify it rings, manually answer, and confirm normal two-way audio. Repeat with the screen locked and with Call Assistant removed from Recents.
5. Repeat the selected-number call while locked and after removing the app from Recents. Repeat using the 2-second and 5-second delays. During a delayed test, decline the call or disable the selected entry before the delay expires and confirm the call stays unconnected.
6. Disable the assistant and call from the selected phone. Verify it requires manual answering. If possible, repeat with another call active or held, and with a private caller.
7. Place an ordinary outgoing call. Check end call, mute, speaker routing, and keypad tones, plus hold and SIM selection where the phone supports them. Use **Change default phone app** to restore the previous dialler.

## Android behavior and privacy

Caller ID can be spoofed. Treat the allowlist as a convenience setting. Configure international numbers with a leading `+` and a country code. Numbers flagged as private, ambiguous, non-cellular, Wi-Fi bearer, emergency, video, or in conflict with another visible call stay out of auto-answer. Video calls can be manually answered as audio in Phase 1. Android and the carrier control which call and emergency properties are visible. Self-managed calls that the platform withholds may be detectable only through Android's audio mode or call-conflict signal. Android routes outgoing emergency calls through its system phone app. [Android InCallService reference](https://developer.android.com/reference/android/telecom/InCallService)

Call Assistant relies on Telecom binding the native service while the app is out of Recents. OEM battery and background policies can still affect delivery and should be checked on the intended phone. A force-stop is a separate Android state. Reopen the app, check the phone role, and repeat an incoming call after force-stopping. Android may show a call notification instead of opening a full-screen activity, depending on permissions, lock state, and device behavior. [Android full-screen intent requirements](https://developer.android.com/about/versions/14/behavior-changes-14#secure-fsi)

The default phone role supports Telecom call control. Cellular call audio remains under Android's control. The app uses no backend, recording, or microphone permission. An answer request and the later observed Telecom active state are recorded separately. Unit tests use library example metadata for number formatting. Production formatting uses Android PhoneNumberUtils, which should be checked on the device. [Android PhoneNumberUtils reference](https://developer.android.com/reference/android/telephony/PhoneNumberUtils)

## GPT-6 Luna handover

Review `AssistantInCallService`, `CallDecisionEngine`, and `NumberNormalizer` first. Run the build command above once, fix concrete failures, and rerun the affected check. Commit the source, `package-lock.json`, workflow, and Gradle wrapper files. Confirm the existing `origin` is the intended GitHub repository before publishing, then monitor one APK workflow run and report its real artifact link. The physical checklist remains for the device owner.
