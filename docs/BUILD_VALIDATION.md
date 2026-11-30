# Build validation record

Validated locally on November 29, 2026 against the then-current working tree. This is a build/source-boundary record, not a claim that every physical Gemini/glasses flow works. Device scenario results belong in the separate device validation report.

## Passed

```sh
./gradlew --no-daemon :shared:check \
  :phone-app:assembleProductionDebug :glasses-app:assembleDebug \
  :phone-app:assembleProductionRelease :glasses-app:assembleRelease \
  :adb-helper:assembleDebug \
  :phone-app:assembleScenarioDebug :scenario-tests:assembleDebug \
  :phone-app:lintProductionDebug :glasses-app:lintDebug
```

- All requested APK variants compiled and packaged successfully; production release APKs remain unsigned.
- Shared host checks passed 25 cases, including empty/null/binary/UTF-8 payloads, multiple frames, fragmented reads, maximum size, invalid lengths, truncated/closed streams, and capture-ID JPEG framing/bounds/copy behavior.
- Current-session readiness checks passed nine cases, including rejection of a previous sequence's stale ready stage.
- Android lint reported **zero errors** for phone production-debug and glasses debug. It still reports 19 phone warnings and 11 glasses warnings, including English-only text construction, duplicate SDK declarations, and platform/UI compatibility conventions. No global lint baseline was introduced to hide errors.
- The production release APK passed the negative test-boundary check: no test bridge, scenario Binder contract, instrumentation runner or scenario signature permission.
- The scenario target APK passed the positive boundary check: its signature-protected test bridge and contract are present.
- The test-safety source check passed for the independent driver, read-only settings policy, signature boundary and test-only APK declarations. Five regression cases for that guard also passed, including previously dangerous instrumentation/settings-write layouts.
- The source-tree guard passed for prospective Git contents and the official Gradle wrapper checksum.
- Nine host-only Wi-Fi development-tool tests passed: explicit opt-in, optional persistent port, model/authentication refusal, safe stop, and radio/flag-gated keeper behavior with PID cleanup, restart-before-launch ordering, wireless identity mismatch, and stale-PID rejection. Host/device shell syntax checks passed. These mocks do not establish firmware behavior.
- Python tooling compiled and the fast build shell script passed syntax checking.

After adding optional Wi-Fi tooling, `:shared:check :glasses-app:assembleDebug :glasses-app:lintDebug` was rerun successfully against the updated glasses service.

The Gradle 8.9 wrapper JAR was verified against Gradle's published SHA-256. The wrapper also pins the distribution checksum. CI action references are pinned to inspected upstream commits.

## Not established by these checks

- GitHub-hosted CI has not run merely because a workflow file exists.
- A compiled scenario driver is not a passed device scenario suite.
- Synthetic speech does not prove physical microphone routing, audibility, or native Gemini conversational barge-in quality.
- Account availability, current Gemini UI compatibility, secure authentication, minimized/screen-off behavior, and firmware-specific gesture/radio behavior need their own recorded device results.
- Initial prototype provenance still needs maintainer confirmation before publication; dependency inspection is not proof of authorship.

Run the same checks again after source changes and review the actual release candidate before publication.
