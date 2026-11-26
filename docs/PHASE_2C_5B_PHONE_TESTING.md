# Phase 2C-5b phone testing

Branch: `feature/2c-wellbeing`, based on `neon-auth` because it is not an ancestor of local `main`. No commits or pushes.

## Removed inventory

The legacy `MeditationViewModel.kt` and `sleepViewModel.kt` and their old `MeditationScreen.kt` / `SleepScreen.kt` are replaced by the shared catalog screen and `WellbeingViewModel`.

Removed five hardcoded entries from each ViewModel: Bird Chirping, River Sounds, Meditation Bell, Tibet Bowl, Wind Ambience. Each had an image and audio URL: 20 URLs total, with embedded admin-mode query strings (including misspellings).

Removed embedded project `688e73ad002a00fce059`, bucket `688e78db003b3cca2de2`, and these ten unique file IDs:

- Images: `688f6004003d86aea9d1`, `688f603c0023b548e5f2`, `688fd283002713e0a8dc`, `688f601200079a609a32`, `688f5fe700073bccc8a0`.
- Audio: `688f5d0700007afbdece`, `688f5ddd0004ba9ad2dc`, `688f5d1d000bb4901c31`, `688f5dfe0019ed01cef0`, `688f5dc200145854e754`.

Removed the legacy security test asserting those media sources were retained, and the provider link in README. The starting branch had no provider SDK dependency, Gradle alias, manifest configuration, client initialization, or separate provider config to remove. Historical git objects and generated build artifacts are not rewritten.

## Screens and behavior

Library has meditation/sleep and need filters, refresh, loading/error/empty states, image details, and non-looping playback through MusicService/Media3. All catalog pages are fetched; public metadata is cached in memory for five minutes. A playback URL is resolved on every play and removed from the player on stop/end. There is no playback URL persistence.

Playing creates one activity session. Natural end completes it; Stop, navigating away, playback failure, or backgrounding abandons it best effort. Feedback offers better/same/worse/skip and optional before/after 1?10 scores, after the terminal status is confirmed. Explicit status retry preserves the intended completed/abandoned status. A lost session-create response is never automatically replayed.

Mood has labels, a 1?10 score, save and the last 30 days of server history. Drafts and loaded history are memory-only. Failed/ambiguous saves show ?Not saved yet? and require checking server history before deliberately entering a new check-in; there is no automatic retry or durable offline queue. Closing the app can lose drafts.

Privacy & consent reads personalized recommendations on open/resume and after changes. It never changes the displayed toggle optimistically and disables it when the server state is unknown. Notice version: wellbeing-v1. The Android app has no voice recording or backend audio upload flow, so no voice_processing prompt is needed.

## LAN media and API setup

The Wi-Fi IPv4 observed during implementation was `10.211.176.91`. Verify yours using `Get-NetIPAddress -AddressFamily IPv4`; replace this address everywhere below if it changes. PC and phone must be on the same private Wi-Fi without client isolation. Keep the existing backend development database configuration; do not substitute production credentials.

1. In a normal PowerShell terminal, serve only public frontend assets (no repo or .env files are served):

```powershell
Set-Location C:\Users\abhin\Desktop\EmotionSense-AI
python -m http.server 3001 --bind 10.211.176.91 --directory .\frontend\public
```

The media base is `http://10.211.176.91:3001/media/`. Do not serve with `--directory` pointing to the repository root. Stop with Ctrl+C.

Alternative Next dev server, from `EmotionSense-AI\frontend`:

```powershell
npm run dev -- --hostname 0.0.0.0 --port 3001
```

2. In a second normal PowerShell terminal:

```powershell
Set-Location C:\Users\abhin\Desktop\EmotionSense-AI\backend
$env:NODE_ENV = 'development'
$env:PORT = '8080'
$env:PUBLIC_MEDIA_BASE_URL = 'http://10.211.176.91:3001/media/'
.\scripts\dev-with-windows-ca.ps1
# Or npm run dev if the Windows CA helper is unnecessary.
```

The helper retains TLS verification and trusts the existing Windows-trusted Kaspersky root for Node upstream calls only. It does not make the phone trust a local HTTPS certificate. Nodemon uses the existing watcher configuration; environment changes require restarting it. HTTP media is accepted only for the exact NODE_ENV=development. A configured HTTP media base refuses startup in production, test, or an unset environment.

3. In MindHavenApp's ignored `local.properties`, set this property, preserving sdk.dir and all other existing properties:

```properties
mindhavenDevApiUrl=http://10.211.176.91:8080
```

Rebuild after changing this property. Debug generates a cleartext exception for exactly this host, without subdomains. Media and API should use the same host (ports may differ). Release retains the HTTPS-only network configuration. No extra CA installation or disabled TLS verification is needed on the phone.

4. In an **Administrator PowerShell** terminal, allow incoming traffic on private networks only:

```powershell
New-NetFirewallRule -Name 'MindHaven-Dev-LAN' -DisplayName 'MindHaven development API and media' -Direction Inbound -Action Allow -Protocol TCP -LocalPort 8080,3001 -LocalAddress 10.211.176.91 -RemoteAddress LocalSubnet -Profile Private
```

This rule is supplied for you to run; the implementation did not modify your firewall. Ensure Windows identifies the Wi-Fi as Private. Kaspersky may have its own firewall or network filtering; review its local-network settings if Windows allows the connection but it still fails. Do not disable certificate checks.

Remove the rule afterwards, again as Administrator:

```powershell
Remove-NetFirewallRule -Name 'MindHaven-Dev-LAN'
```

5. Enable USB debugging, unlock the phone, and accept its USB debugging authorization. From MindHavenApp:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" get-state
.\gradlew.bat testDebugUnitTest assembleDebug connectedDebugAndroidTest
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r .\app\build\outputs\apk\debug\app-debug.apk
```

Use install -r to retain app data and test restart persistence. Open a known file under the media base in the phone browser first. If the library is empty, confirm published development catalog entries exist using the existing approved catalog seed workflow; this implementation does not modify the database.

## Phone checklist

- Browse Library; change meditation/sleep and need filters; open image details.
- Play a short track all the way to its natural end; submit better/same/worse with optional before/after scores.
- Play another track; Stop early; choose Skip. Confirm no looping or duplicate session create.
- Save a mood check-in and refresh history.
- Enable airplane mode during mood entry; attempt Save; verify Not saved yet and preserved in-memory input. Reconnect and check history before deliberately entering a new check-in. Nothing submits automatically.
- Toggle personalized recommendations; restart app; reopen Privacy & consent and confirm the server value persists.
- Restart app again; confirm the existing login restores and the catalog still loads.
- Leave/background during playback; confirm it stops and offers feedback on return. Kill the process only to check best-effort limitations, not guaranteed delivery.

Instrumented tests include full screen journeys with real Media3 playback of silent WAV fixtures and an API test double. They do not prove live backend saves, login restoration on a physical phone, audible speaker output, or the LAN network/firewall setup. Those require the checklist above. Session abandon is best effort if networking is lost or the process is killed.

## Validation results

- testDebugUnitTest: PASS, 54 tests, zero failures/errors, including 11 wellbeing ViewModel tests.
- assembleDebug: PASS. APK: app/build/outputs/apk/debug/app-debug.apk.
- connectedDebugAndroidTest: PASS on the local API 37 Android emulator in follow-up testing on 2026-11-07: 14 tests, zero failures/errors. The original physical-device attempt was unavailable; a later physical connection dropped before execution.
- Backend focused catalog, wellbeing routes/entries, activity, and production catalog guard suite: PASS, 20 tests, zero failures.
- Both repositories: git diff --check passed. No DB writes, commits, pushes, deployment changes, or firewall changes were performed.

The built debug APK uses the existing ignored local.properties development API host. Follow step 3 and rebuild to change it to the LAN IP used by the media/API servers.

## Independent Android QA, 2026-11-07

The final combined command `testDebugUnitTest assembleDebug connectedDebugAndroidTest --max-workers=2` passed after the follow-up fixes. Results: 54 JVM tests and 14 instrumented tests, zero failures/errors, plus a successful debug APK build. The emulator was Medium_Phone_API_37.0 (Android 17/API 37). A transient physical-device connection disconnected before execution; the emulator run completed independently.

Four added full screen journeys in WellbeingJourneyTest verify:

- Library selection, real MusicService/Media3 decoding to natural end, exactly one session create, completed status, and Better feedback.
- Real Media3 playback stopped early, abandoned status, and Skip feedback.
- Mood save/history and simulated transport failure with an in-memory unsaved draft and no automatic replay after reconnection.
- Consent updates and a fresh server read after leaving/reopening the consent tab.

The remaining device tests cover library and feedback controls, login/verification/password error screens, package identity, and encrypted token-store recreation/tampering/missing-key handling. Three screenshot captures were inspected for feedback, offline mood, and consent. Silent test audio avoids disturbing the user. API responses and persistence in the added journeys are simulated: there are no database writes and no user credentials are used. No backend server was listening during this run, so live account persistence across app restart, LAN media delivery, real airplane-mode networking, and backend catalog image delivery remain unverified by these tests.

Failures found and corrected:

- Espresso 3.6.1 used InputManager reflection that fails on API 37. Test-only libraries now use Espresso 3.7.0 and AndroidX JUnit 1.3.0; production dependencies are unchanged. See https://developer.android.com/jetpack/androidx/releases/test#espresso-3.7.0.
- The sample package smoke test expected the old package name; it now checks the configured application ID.
- Screenshot review exposed stray question marks in the Starting and History labels; these now use plain ASCII text.

Reports: `app/build/reports/androidTests/connected/debug/index.html`, `app/build/reports/tests/testDebugUnitTest/index.html`, and `app/build/reports/wellbeing/final-all-checks.log`. No commits/pushes, deployment changes, or database changes were made. The headless emulator was shut down after testing.
