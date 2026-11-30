# Device validation — Gemini developer preview

Observed on November 29, 2026. This records two passing full scenario runs on the development pair, including the final v1 source candidate. It is not a hardware soak result or a compatibility promise for other versions.

## Environment

| Component | Version |
|---|---|
| Glasses | Rokid RG-glasses; Android 12 / API 32; base build SKQ1.240613.001 release-keys |
| Phone | Pixel 9 Pro XL; Android 17 / API 37 |
| Google app | 17.78.14.sa.arm64 |
| Gemini app | 1.0.1009090390 |

## Full scenario run

**20 PASS, 0 FAIL, 0 BLOCKED** after capture-identity and decoder-arbitration fixes. This used the signature-protected scenario phone variant and independent driver; no accessibility-setting rewrites or screen projection. Speech fixtures were supplied to the real on-device decoder, not acoustically played through the glasses. The concurrent microphone case separately required active unsilenced native Gemini and companion recordings, plus the companion’s actual Bluetooth SCO input route.

| Case | Result |
|---|---|
| preflight same signature test bridge | PASS |
| isolated engine nonvisual fixture decodes without matching | PASS |
| isolated engine negated fixture decodes without matching | PASS |
| isolated engine visual fixture matches without camera side effect | PASS |
| hardware account and helper preconditions | PASS |
| foreground live is confirmed not just bluetooth | PASS |
| home concurrent bluetooth microphone health | PASS |
| home nonvisual speech decodes without photo | PASS |
| home negated photo request does not capture | PASS |
| home visual speech captures new photo and returns live | PASS |
| other app visual request | PASS |
| notification shade does not block photo handoff | PASS |
| cancelled recognition cannot deliver late photo | PASS |
| trusted screen off request | PASS |
| new request supersedes photo readout | PASS |
| duplicate requests produce single new session | PASS |
| stale test command is rejected | PASS |
| transport disconnect recovers without process restart | PASS |
| no screen projection | PASS |
| all accessibility services preserved | PASS |

Tested APK SHA-256 values:

```text
phone scenario: 684a33bcdd77eaaeba62c77fd986150029086fa013b7ce6bb44a62d7217ccdb8
independent driver: e6c27cbfa1e49059cb1e1e1acfb8121415b8c2052f9772523b7315c0666acf04
glasses at full-suite run: 852c09c64ae45ad40be87e4576f7d7978430916475d8d88a2b4f943339c3bf21
```

The subsequent glasses HUD change replaces OFFLINE with Reconnecting and delays recovery captions by 2.5 seconds to preserve answers across brief link loss. It compiled and passed lint, but the full suite above predates that UI-only change. The final normal phone build excludes the scenario service/permission and passed the production-boundary check. A normal-build smoke handoff captured a fresh photo, played the answer and reached verified Gemini Live.

## Physical user acceptance on the normal build

On November 29 the wearer confirmed a fresh description and current captions after
speaking through the glasses with Gemini minimized. The wearer also confirmed that
“Gemini Live” is readable at the upper-right. Device logs independently showed the
background recognizer using Bluetooth SCO input without silencing, matching the
visual request, receiving a new capture ID, and preparing/sharing a fresh JPEG.
This is human acceptance of that flow and label on the development pair; it is not
acceptance of untested devices, all lighting conditions or native interruption.

Normal-build APK SHA-256 values for this acceptance:

```text
phone: 3ad5cd67d0576ac3e26e002a2b3ebb9a30de29c0910c0ee0fc812ad6d0aef7ca
glasses: 8b65e1973cf355e35f9cbca560c8ce2fdaa412b4b9c209e06c332ce2bb148d6d
```

## Final v1 source-candidate rerun

After adding the glasses permission-start guard and setting version 1.0.0.0 /
Android versionCode 10, the complete device suite was run again: **20 PASS,
0 FAIL, 0 BLOCKED**. This includes the final reconnect-caption UX change.
Host protocol (25), current-session readiness (9), harness safety (5), and Wi-Fi /
release-tool checks (17) also passed; ordinary release/debug/scenario builds and
Android lint completed without errors.

Tested development-signed APK SHA-256 values:

```text
phone scenario: 23507703be3767ac14d953eb3996a0ac0e4fb70dd6e0aa8ccfb92d74e964c4f2
glasses debug: 1342cf1d9a3f219f0c7e355306b4091f5fdbaa71d946f0c9022278a8ef967aef
independent driver: 200caa23750ac6315c8b1b4a832dcb7bc6cf57f32e2489f09c1b91da8400fc72
```

Public APKs are ordinary non-debuggable production releases with a separate,
maintained signing identity. Their signatures, alignment, package/version pair
and absence of the scenario bridge are verified during packaging. They have not
been installed over the personal development pair: Android requires a destructive
one-time reinstall for that certificate change. The working development setup is
preserved; follow INSTALLATION.md if voluntarily migrating later.

The maintainer accepted the physical core flow and requested publication with the
following limitations visible. They are follow-up coverage, not passing tests.

## Earlier failures and fixes

- A late PHOTO status from an earlier request could close the next capture. Controls, JPEGs, delayed callbacks, HUD messages and handoffs now carry capture identity; stale work is rejected. The superseded-readout and reconnect cases passed after this fix.
- An expanded notification shade hid Gemini from the helper. A requested handoff now dismisses that overlay through Android accessibility without dismissing notifications or bypassing authentication. The explicit shade-recovery case passed.
- A standalone probe passed 6/6 after the glasses call/audio profile was reconnected. The preceding disconnected-profile run failed the microphone case; an installed app or Live label was not counted as a connected glasses microphone.
- The first broad run had 15 passes and five failures: three isolated decoder cases competed with the real background listener, and two visual-request cases timed out. A test-only group lease and decoder teardown grace prevent overlapping recognition sessions. The complete rerun above passed, including both formerly failing visual cases. Failed local reports were retained rather than rewritten.

## Release-tool verification

The actual SDK signer exposed a shared-password-file EOF case that mock-only
checks had not caught. Packaging now uses apksigner's documented keystore-password
fallback for a shared store/key password file, including file aliases; distinct
password files remain explicit. The real production pair was then aligned,
signed and verified successfully. Eight release-tool regression checks and nine
Wi-Fi checks pass (17 combined).

GitHub-hosted build and PR checks passed after selecting the supported
`platform-tools` SDK package explicitly. The retired `tools` package failure is
retained in run history, not counted as passing.

## Remaining validation and maintenance work

- The full corrected suite passed again on the v1 source candidate. Clean-profile acceptance of the public APK pair on physical hardware remains open. Release signatures and metadata were verified during packaging, and GitHub-hosted CI results are available on the release source commit.
- Physical spoken minimized refresh, the fresh description, current captions and upper-right label readability are now wearer-confirmed on the normal build above. Repeat the relevant acceptance checks if release behavior or artifacts change.
- Native Gemini spoken-response interruption/barge-in, controlled incoming-call recovery, long-running idle/battery/thermal behavior, and a credential-required lock-screen flow need separate human/device checks. The suite does not make calls or enter credentials.
- At release, workstation disk capacity prevented installation of the Android 34 system image. The [clean-profile follow-up](#android-14-clean-profile-follow-up) records the emulator results obtained after publication.
- Confirm prototype provenance/attribution, release signing custody, maintainer access, private reporting routes and repository protections before publication.

Raw logs, camera scenes, speech fixtures, local addresses and account data are deliberately excluded from this public summary. See [test strategy](testing-strategy.md) and [release gate](RELEASING.md).

## Android 14 clean-profile follow-up

On November 30, the matching public `v1.0.0.0` APKs were checked against the release SHA-256 list and installed by ADB on a new Android 14/API 34 ARM64 Google APIs emulator (system image revision 14).

| Phone setup case | Observed result |
| --- | --- |
| First denial and permanent denial | Android kept the app on its setup screen with actionable permission text. Refresh was disabled, the bridge service was absent, and the app did not crash. Repeated denial set Android's `USER_FIXED` flag for Nearby devices and microphone. |
| Nearby devices restored while microphone remained denied | After granting Nearby devices in Settings and selecting Start bridge, Android reported a running `connectedDevice` foreground service. Refresh stayed disabled and the setup screen still showed the missing microphone grant. |
| Microphone restored | Granting microphone access in Settings updated the setup screen. Refresh stayed disabled before a glasses session. |
| Accessibility helper setup and recovery | The **GlassBridge helper** bound when enabled through Android Settings. Turning it off produced the helper setup state again. Re-enabling it rebound the service. |

| Glasses setup case | Observed result |
| --- | --- |
| First denial and permanent denial | The HUD showed the Nearby devices recovery message. The trigger service stayed stopped. Repeated denial set Android's `USER_FIXED` flag for Nearby devices and Camera. |
| Nearby devices restored while Camera remained denied | After granting Nearby devices in Settings and reopening the app, the HUD showed the Camera recovery message. |
| Camera restored | After granting Camera in Settings and reopening the app, the trigger service ran and the HUD waited for a connection without signaling Live. The app did not crash. |

This emulator covered permission and service startup through the app launcher and Android Settings. The firmware-specific temple gesture, worn camera behavior, Bluetooth audio, and signed-in Gemini still need a spare-hardware test with the public APK pair.
