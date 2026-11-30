# Testing strategy and release evidence

GlassBridge combines an app we control, Android audio/camera policy, Rokid firmware,
and Google's signed-in Gemini UI. A green unit test cannot prove that combination
works on a particular pair of devices. Each layer has its own evidence and limits.

## Safety rules

The scenario instrumentation targets its **own QA package**, not the phone helper.
Starting `am instrument` against the helper would restart its process and can leave
Android's bound AccessibilityService marked crashed. The old prototype attempted
to repair this by rewriting `enabled_accessibility_services`; that approach was
removed. The runner never changes that setting, toggles services, revokes
permissions, changes trust/lock settings, enters credentials, force-stops the phone
app, or places external calls/messages. It snapshots the complete enabled-service
string before a run and requires it to remain identical afterward.

A signature-protected Binder adapter exists only in the `scenario` target flavor.
Both the scenario target and QA driver are `testOnly` APKs. The ordinary
`productionDebug` and `productionRelease` artifacts contain neither that service
nor its control permission. There are no production debug intents. Test operations
carry an expected session sequence and stale commands are rejected.

Run the safety policy check before builds:

```sh
python3 tests/tools/check-test-safety.py
```

## Layers

| Layer | Runs where | What it establishes | What it does not establish |
|---|---|---|---|
| Protocol checks | JVM/CI | framing, malformed/truncated input, EOF, UTF-8 and payload bounds | Android or hardware behavior |
| Build/lint and manifest checks | CI | production/scenario isolation, compile compatibility, static issues | compatibility with a future Google UI version |
| [Virtual pair smoke](#virtual-pair-smoke-test) | Two Android 14 emulators | Bluetooth pairing and RFCOMM, fresh JPEG transfer, automatic reconnect and simulated Android call states | Rokid firmware behavior, native Gemini and call audio |
| Isolated recognizer scenarios | Pixel with installed local model | synthetic PCM traverses the real on-device decoder; positive, nonvisual and negated phrases; no camera side effect | glasses microphone acoustics or simultaneous capture |
| Concurrent microphone probe | Worn glasses + active Live | actual Bluetooth input route and nonsilenced recording configurations for both Gemini and companion | perceptual speech quality or cloud response quality |
| Real handoff scenarios | Worn glasses + Pixel + account/network | new photos, UI handoff, actual Live controls, replacement/cancellation and reconnect | every firmware/account variant |
| UX acceptance | Human with glasses | legibility, comfort, tone timing, native barge-in, understood errors | exhaustive state-space coverage |

The test readiness predicate requires an active session, a valid current sequence,
the helper's sequence equal to that current sequence, and the verified Live stage.
Checking only a new counter plus `stage=4` is insufficient: a cancelled prior
session can leave a stale Live stage. Nine JVM regression cases guard that exact
observed false-positive condition. Capture IDs independently bind each JPEG, HUD
status, camera watchdog and handoff to the glasses request that created it. An old
PHOTO message must never close a newer request's camera. The phone serializes
controls and image selection on its main thread; delayed handoffs check both
sequence and capture identity.

CI compiles the Android targets and runs deterministic checks. It must not claim
real Gemini/cloud/device tests ran on a generic emulator.

## Virtual pair smoke test

The repository defines two disposable Android Virtual Devices (AVDs) and runs
the ordinary phone and glasses APKs on them. The emulator and Android image come
from the official SDK. The runner exercises Settings pairing, the apps' actual
Bluetooth RFCOMM connection, Camera2 capture, capture-ID matching, camera closure
and automatic reconnect. It also verifies a simulated call rings, can be
answered and returns Android Telecom to idle. The glasses launcher substitutes
for the physical temple gesture during this test.

On an Apple Silicon Mac, use JDK 17, Python 3.9 or newer, and an Android SDK with
Command-line Tools (latest). Set `ANDROID_HOME` to that SDK, then install the
required packages through `sdkmanager` and accept the applicable SDK terms.
Allow disk space for the shared SDK image and two temporary AVD data directories.

```sh
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$ANDROID_HOME" \
  emulator platform-tools 'platforms;android-34' 'build-tools;34.0.0' \
  'system-images;android-34;google_apis;arm64-v8a'
./gradlew :phone-app:assembleProductionDebug :glasses-app:assembleDebug
python3 tests/virtual_pair.py
```

The runner creates fresh AVDs, pre-grants app permissions on those AVDs, and
uses local console ports 5574 and 5576. If those ports are occupied, choose
another even starting port with `--console-port`. Each device command checks the
name of the AVD created for that run. The report directory appears at startup
and retains logs after the runner shuts down its emulators and removes their
temporary data. An alternate SDK layout can supply `--sdk` and `--avdmanager`.
Use `--phone-apk` and `--glasses-apk` to test a matched pair of ordinary APKs.

This local smoke test uses a virtual camera and simulated call events. Keep the
real-device gates for Rokid firmware, the temple gesture, worn camera behavior,
audio routing and signed-in Gemini. The separate clean-install permission
matrix covers the denial paths. [Android SDK terms](https://developer.android.com/studio/terms) ·
[Emulated calls](https://developer.android.com/studio/run/emulator-console#telephony)

## Local speech fixtures

Speech fixtures are generated locally and excluded from Git. The repo contains
only their short text prompts. Do not redistribute generated audio or local test
APKs without checking the chosen voice/recording rights.

```sh
python3 tests/generate-fixtures.py
# Or use authorized visual.wav/nonvisual.wav/negated.wav recordings:
python3 tests/generate-fixtures.py --source-dir /path/to/authorized-recordings
```

The generator supports an installed `espeak-ng` engine or macOS `say`, normalizes
through `ffmpeg` to 16 kHz mono PCM16LE, appends silence, and writes local fixture
hashes and provenance. It does not download a voice or record a microphone.

## Build and run

With Android SDK platform 34, Build Tools 34.0.0 and JDK 17:

```sh
./tests/build-scenario-target.sh
./tests/build-tests.sh
python3 tests/run-device-scenarios.py --serial PIXEL_ADB_SERIAL --mode recognizer --install
```

Gradle equivalents are `:phone-app:assembleScenarioDebug` and
`:scenario-tests:assembleDebug`. Install both artifacts using the same signing
certificate. The manual scripts use the local `debug.keystore` by default, or
`ROKID_TEST_KEYSTORE` if supplied. Do not automatically uninstall an existing app
on a signing mismatch: that can erase setup. Use a consistent debug key or a
separate test device.

Run only one controller against the devices at a time. Keep Android's microphone
privacy toggle enabled for recording, the glasses worn, and the real camera
unobstructed for hardware modes. Enable the GlassBridge accessibility helper
manually before hardware scenarios. If Android has marked it crashed after a
package update, recover it manually; the runner will report `BLOCKED` instead of
rewriting system configuration.

```sh
# No glasses camera/cloud call required; real local speech decoder only:
python3 tests/run-device-scenarios.py --serial PIXEL_ADB_SERIAL --mode recognizer

# Actual fresh Live session and simultaneous microphones:
python3 tests/run-device-scenarios.py --serial PIXEL_ADB_SERIAL --mode probe

# Full real-device suite; sends actual requested photos to signed-in Gemini:
python3 tests/run-device-scenarios.py --serial PIXEL_ADB_SERIAL --mode suite
```

Failure screenshots are off by default because phone screens can contain private
content. Add `--capture-screenshots` only for local review. Reports, fixture PCM,
logs and APKs are ignored and must not be committed. The host returns 0 only for
all selected cases passing, 1 for failed behavior, and 2 for incomplete/blocked
runs. A decoder error or missing hardware is never counted as a successful
negative test: negative cases require actual injected speech to be decoded. Each
negative/isolated fixture runs through the entire paced PCM stream, writer EOF,
and normal segmented-session completion before assertions and a 750 ms decoder
teardown grace. A partial result alone does not finish a case, and recognizer
errors remain failures rather than being retried into a pass. Isolated probes
wait for package/connection bootstrap to settle; an unrelated real-session
sequence change is reported as blocked and requires a settled rerun.

## Automated scenario matrix

| Scenario | Main assertion |
|---|---|
| Isolated visual phrase | decoder matches synthetic visual request with no real camera side effect |
| Nonvisual and negated phrases | decoder actually returns text, but matches/session sequence remain unchanged |
| Foreground startup | helper verifies actual `End Live mode` controls for the same current session sequence, not merely Bluetooth connection or an old Live stage |
| Minimized/Home | companion route is Bluetooth, not phone mic; Gemini and companion both actively receive audio |
| Home visual request | synthetic speech causes a newer camera session and returns to actual Live |
| Another foreground app | same flow while Android Settings is on top |
| Expanded notification shade | the requested handoff dismisses the shade and reaches actual Live |
| Recognition cancelled mid-utterance | late decoder callbacks cannot trigger a photo |
| Screen off, already trusted | a request can capture and return without bypassing authentication |
| New request during photo readout | newer sequence supersedes the earlier handoff/readout |
| Rapid duplicates | one new session rather than repeated submissions |
| Stale control | rejected by expected sequence; no state change |
| Transport disconnect | reconnect and a new valid session without killing the app |
| Privacy and coexistence | no phone screen projection; full pre-run accessibility service set remains intact |

Do not force a securely locked state, disable camera/wear/privacy policy, or make a
phone call to turn a blocked test green. Camera disabled-by-policy errors require
recovery under legitimate worn-device conditions. The exact current native Gemini
UI/model/account and device firmware belong in each release's compatibility report.

## Manual and clean-profile release gates

These cases are separate from synthetic scenarios and must be recorded as tested,
blocked, or not run:

- Speak through the actual glasses microphone while walking away from the phone.
- Interrupt a native Gemini spoken response and verify native barge-in, audio
  continuity, and the next response/caption. Injected PCM into the companion's
  recognizer does not establish Gemini's conversational barge-in.
- Confirm the upper-right **Gemini Live** indicator means actual ready state, with
  captions at the bottom and the rest of the waveguide black/transparent.
- Confirm current-turn captions clear on a new utterance and do not lag one turn.
- In a disposable emulator/profile, deny Bluetooth/microphone permissions on first
  install: no premature microphone FGS, no setup auto-minimize, and disabled refresh
  until a glasses session exists. Never revoke the personal device's setup for this.
- Check large font, TalkBack labels, concise errors, camera-policy retry, camera
  consent/grant followed by a fresh request, device removal/re-wear, and privacy
  toggles. See [UX review](UX_REVIEW.md).
- Check trusted and genuinely credential-required lock screens. The latter requires
  the user to authenticate; the app must not pretend it bypassed Android security.
- Check incoming call/another recorder interruption on a controlled test device;
  no automated external call is made by this suite.

An alpha may document unsupported or blocked device/account combinations. A release
must not advertise background visual requests, native interruptions, or device
support as verified unless the corresponding real-device and manual gates passed.
