# GlassBridge

Ask Gemini about what you see through Rokid glasses, with an Android phone doing the handoff to the signed-in Gemini app.

**GlassBridge 1.0 — Gemini release.** This is an independent community project, not an official Google or Rokid integration. It currently supports Gemini only. It sends **on-demand photos**, not a continuous video feed. See the recorded device results and remaining limitations below.

## What it does

1. Hold the glasses' AI temple gesture.
2. The glasses capture a photo without showing a camera preview on the HUD.
3. The phone attaches that photo to Gemini, reads the short description, and opens Gemini Live.
4. Talk through the glasses. Ask “what do you see?” or “what about now?” to request another photo.

The glasses show a small **Gemini Live** indicator at the upper-right and response captions at the bottom. Photo refreshes temporarily leave Live for the app-to-app handoff, so they can take roughly 15–25 seconds. Your Gemini app/account handles the model conversation; the bridge does not require a Gemini API key.

## Current support

| Component | Development hardware | Status |
|---|---|---|
| Glasses | Rokid RG-glasses, YodaOS / Android 12 (API 32) | Primary hardware under test |
| Phone | Pixel 9 Pro XL, Android API 37 | Primary phone under test |
| Gemini | Official Android Gemini/Google app, signed in | Required; UI changes can break automation |
| Other glasses, phones, languages or assistants | Not yet validated | Contributions welcome; no compatibility promise |

The source builds with Android SDK 34 and requires Android API 31 or newer. Foreground handoff uses that baseline; minimized on-device voice commands require **Android 13 / API 33 or newer**, an available English on-device speech model, microphone permission, and a working glasses audio route. Commands currently target English. These are feature requirements, not a claim that every compatible-version phone is validated.

## Download and install

Download the matched **phone** and **glasses** APKs from
[GitHub Releases](https://github.com/thetangstr/GlassBridge/releases/latest).
Each release includes SHA-256 checksums and the public signing-certificate fingerprint.
Follow the [installation guide](docs/INSTALLATION.md), including Bluetooth audio,
permissions and accessibility setup. Building source is optional for users.

Only the production APK pair is for ordinary use. Scenario/QA APKs are developer
infrastructure. Existing prototype/debug installs use a different signing identity;
read the migration notes before attempting to replace them.

## Build

Install JDK 17 and Android SDK Platform 34 / Build-Tools 34.0.0, then set `ANDROID_HOME` (or configure the SDK in Android Studio).

```sh
./gradlew :phone-app:assembleProductionDebug :glasses-app:assembleDebug
```

Gradle uses a checksum-pinned wrapper and writes outputs under `.gradle-build/`. Debug APKs are signed with the ignored project-local development key. Do not distribute the scenario test variant as a normal release.

For the optional fast SDK-only build:

```sh
./build.sh
```

That produces the two debug APKs under `dist/` and creates an ignored local `debug.keystore` if necessary. It is intended for iteration on the connected development pair. Both build paths reuse the same ignored project-local development key. Keep that key if you need in-place updates on your own devices; do not publish it.

See [building and signing](docs/BUILDING.md) for details. Gradle release builds are unsigned; the maintainer packages and signs them with `scripts/package-release.py` using private credentials. No signing key belongs in Git.

On Apple Silicon, the [virtual-pair smoke test](docs/testing-strategy.md#virtual-pair-smoke-test) runs both apps on disposable Android 14 emulators and checks Bluetooth, camera transfer and reconnect without physical devices.

## Device setup

1. Download and install the matched release APKs, or build them for development. Install the glasses APK on the glasses and the phone APK on the phone. Use `adb devices -l` to identify each device; never copy someone else's serial or IP address.
2. Pair the glasses and phone in Android Bluetooth settings. Both the data connection and glasses microphone/speaker audio profiles must work.
3. On the phone, open the bridge and grant the permissions it requests. Enable **GlassBridge helper** in Android accessibility settings. Leave other accessibility services enabled.
4. Install and sign in to the official Gemini app; complete its first-run screens yourself.
5. Wear the glasses and hold the AI temple gesture. Wait for the description and ready cue before speaking.

The helper reads and operates Gemini's UI. Android may require authentication before handing a photo to Gemini. An already-trusted device can dismiss its keyguard through Android's normal Extend Unlock behavior; the bridge does not bypass a PIN, fingerprint, or strong-authentication requirement.

For wireless development, see [wireless ADB](docs/WIRELESS_ADB.md). Debugging is not needed to use an already-installed, working build.

## Reliability and limitations

- The bridge depends on accessibility identifiers in a third-party app, not a supported Gemini integration API. A Gemini update can break attachment, playback, captions, or Live startup.
- Foreground, minimized, another-app and trusted screen-off photo paths passed the development-pair scenario run. See the exact [device validation and remaining gates](docs/DEVICE_VALIDATION.md) and [test strategy](docs/testing-strategy.md); synthetic command inputs do not certify physical speech or every phone/account combination.
- A photo is a snapshot. Looking somewhere else does not update Gemini until another capture succeeds.
- Temple gestures can also invoke Bluetooth hands-free assistant behavior. The handoff must tolerate that competing trigger.
- Repeated requests, call interruptions, Bluetooth loss, authentication, denied permissions and app updates need separate device tests. Simulated tests do not establish microphone acoustics or conversational quality.

## Architecture

```mermaid
flowchart LR
    G[Glasses: trigger + headless camera + HUD] <-->|Bluetooth SPP| P[Phone bridge]
    P -->|Temporary read-only photo URI| A[Official Gemini app]
    H[Accessibility helper] <-->|App handoff + captions| A
    B[On-device speech command listener] -->|Fresh-photo request| P
    P -->|Caption + state| G
```

[Architecture notes](docs/ARCHITECTURE.md) describe boundaries and failure handling. [Privacy notes](docs/PRIVACY.md) describe what the bridge and Google app can see.

## Contribute

Start with [CONTRIBUTING.md](CONTRIBUTING.md). Useful contributions include device compatibility reports, reproducible failures, accessibility/UI adapters, current-turn caption tests, and interruption recovery. Include precise app/OS versions and redact account details and images before sharing a report.

The repository owner reviews initial PRs, with CI and optional AI-assisted review.
See [project governance](GOVERNANCE.md) for review and release responsibilities.
Forks and original contributions are welcome under MIT. Tagged, signed phone and
glasses APK downloads are distributed through GitHub Releases. The exact tested
versions and unrun checks remain visible in the validation report.

[Third-party notices and acknowledgments](THIRD_PARTY_NOTICES.md) distinguish code included in the repository from build tools and external apps. GlassBridge project code is released under the [MIT License](LICENSE), subject to the provenance and third-party notices.
