# Contributing to GlassBridge

GlassBridge currently focuses on Gemini on Rokid glasses with an Android phone. Reliability comes before adding another assistant or widening the advertised support matrix.

## Start with a reproducible change

1. Read the README, architecture and current testing notes. For a new assistant or a broad change, open an issue first to agree on the scope.
2. Fork the repository using GitHub's **Fork** button, clone your fork, and create a topic branch from the current upstream `main`.
3. Build the production variants with the pinned toolchain. See [BUILDING.md](docs/BUILDING.md).
4. Describe the concrete trigger, observed behavior, expected behavior, and affected app/OS/device versions.
5. Keep the change focused, add a meaningful regression check when behavior changes, and record what was actually run.
6. For a UI change, include a synthetic/redacted phone or HUD screenshot and explain its effect while wearing the glasses.
7. Push the branch to your fork and open a pull request targeting upstream `main`. A draft is welcome if you need help or device validation.

A passing compile, a visible “Live” label, an Android foreground service, and a model answer are different claims. Report them separately. Mark missing prerequisites as skipped or blocked, never passed.

## Tests and device state

Use the independent scenario driver and test-only phone variant described in the testing docs. Do not add exported production debug actions. Preserve all unrelated accessibility services and Android security settings. Tests that alter local state must restore it even on failure.

Synthetic speech can test recognition and app state transitions. It cannot certify physical microphone routing, speaker audibility, native Gemini conversational interruption quality, or behavior on untested hardware. Include physical-device evidence for those claims.

## Source and attribution

By contributing, you agree to license your original contribution under the project's MIT license. Do not copy code, assets, audio, or documentation without confirming its license and retaining required notices. Add actual incorporated dependencies to THIRD_PARTY_NOTICES.md; an acknowledgment is not a replacement for license compliance.

Do not commit signing keys, device dumps, personal handoffs, captured scenes, account screenshots, recordings, IP/MAC addresses, or generated APKs. Use placeholders in public setup examples. Review `git diff --cached` before a commit; `.gitignore` alone does not guarantee a clean release.

## Pull request checklist

- State the before/after behavior and why it matters.
- List checks actually run and any limitations or skipped cases.
- Confirm ordinary production/release variants do not contain the test bridge.
- Update setup, privacy, device support, or architecture docs when behavior changes.
- Add upstream source/license notices for any borrowed component.

Please do not claim support for another device solely because the APK installs on it.

## Who reviews and merges?

The repository owner is the initial maintainer and reviews outside PRs. Automated
build/test checks and optional AI-assisted review support that review; they do not
replace human merge responsibility or physical-device evidence. If you do not
have the required hardware, say so and request maintainer testing. Do not fabricate
a passing result or buy hardware solely to submit a documentation improvement.

Read [GOVERNANCE.md](GOVERNANCE.md) for ownership, sole-maintainer review limits,
release access and how additional reviewers can join. Follow the
[code of conduct](CODE_OF_CONDUCT.md). Ordinary contributions use the existing MIT
license; no separate contributor agreement is required.
