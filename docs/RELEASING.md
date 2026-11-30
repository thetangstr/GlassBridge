# Release checklist

The project is a developer preview until its supported flows meet the release gate. Publishing a source repository is not the same as declaring a stable device integration.

## Source and rights

- Confirm publication rights for the inherited prototype. Add precise upstream attribution if borrowed code is identified.
- Keep the MIT license and Gradle wrapper Apache-2.0 notice/license copy.
- Run `python3 scripts/check_source_tree.py` against the complete prospective Git contents. Review ignored files and staged diffs separately.
- Exclude signing keys, personal handoffs, device dumps, captured images/audio and generated APKs from source commits.
- Do not redistribute local speech fixtures without documented permission.

## Build and isolation

- Run the pinned Gradle wrapper, host protocol checks, production builds, scenario builds, and Android lint.
- Run `python3 scripts/check_release_boundary.py path/to/production-release.apk` against the actual release candidate.
- Confirm the normal release does not contain the test-only service, signature test permission, synthetic input controls, or a default-enabled unauthenticated TCP listener.
- Build/sign in the release environment. Do not commit the private signing material. Record artifact hashes and the source commit.

## Device evidence

Record results for the exact glasses firmware, phone Android version, Google/Gemini versions, and bridge version. Exercise:

- First install, permissions, pairing and accessibility setup.
- Hardware trigger, fresh camera image, useful description, audible answer, actual Live readiness and current-turn HUD captions.
- Foreground, minimized, another app, trusted screen-off, and strong-authentication-required behavior.
- Rapid repeat requests, superseding a pending photo/readout, recognition cancellation, transport loss/reconnect, and app/service restart.
- Microphone route and concurrent capture without silencing Gemini, plus real physical microphone/speaker and conversational interruption checks.

Distinguish passed, failed, skipped, blocked, and not tested. A simulated recognizer-input test does not prove acoustic microphone behavior or native model barge-in. Missing accounts/hardware are prerequisites, not passing tests.

## Publication

Review the UX findings, current support matrix and remaining limitations before attaching APKs or announcing stability. Keep a changelog entry and a rollback path. The maintainer owns the final publication decision; a passing compile alone is not the release gate.

### Gemini v1 acceptance

Before tagging `v1.0.0`, close reproducible failures in the advertised path,
including interrupted/superseded captures and minimized fresh-photo requests.
Run the real-device scenario suite on the release candidate and record manual
voice/audio, interruption, caption and UX results separately. Repeat corrected
failure cases to establish recovery rather than reporting one lucky attempt.
An incomplete core flow blocks stable v1; use a clearly labeled prerelease for
early testers instead of silently omitting failures.

First-install setup must be usable from the public instructions on a clean test
profile/device. Record which phone/glasses/Google app versions passed and which
are unsupported. A hardware-camera permission or authentication prerequisite may
be blocked, but must produce a clear, actionable status rather than a false Live
indication.

### Public repository and downloads

- Configure the repository review/security settings in [GOVERNANCE.md](../GOVERNANCE.md), confirm the maintainer account, and add working code-owner rules.
- Enable and test private vulnerability reporting. Update SECURITY.md with the actual route. Confirm a private conduct contact route as well; do not advertise an unmonitored inbox.
- Publish source, license, notices, build/setup instructions and contribution guidance together. Credit incorporated work with its actual upstream source and license.
- Sign the production phone and glasses APKs using maintained release keys. Record certificate SHA-256 fingerprints, retain secure backups, and verify both APK signatures. Do not publish scenario or debug APKs as the official stable release.
- Create a tag tied to the reviewed source commit. Attach `GlassBridge-<version>-phone.apk`, `GlassBridge-<version>-glasses.apk`, `SHA256SUMS`, and release notes to the corresponding GitHub Release. Users should not need to compile source to try it.
- Include install/update instructions, permissions and accessibility explanations, exact compatibility results, snapshot-versus-video behavior, known limitations, and recovery/rollback steps. Updating should preserve setup when the signing identity permits it.
- Download the assets from the draft release, verify their hashes/signatures and install that exact APK pair on the acceptance devices before publishing. Retain the previous working release and explain when downgrading requires reinstalling.
- The public announcement follows acceptance and artifact verification. Do not configure automatic publishing from untrusted PRs or from a green build alone.
