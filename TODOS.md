# Follow-up work

## Testing and compatibility

- **Priority: P1** — Test a clean install of the public APK pair on spare hardware, including the temple gesture and fresh-photo flow. [Android 14 emulator permission and helper checks](docs/DEVICE_VALIDATION.md#android-14-clean-profile-follow-up) passed.
- **Priority: P1** — Record physical native Gemini barge-in and controlled incoming-call recovery. Synthetic input/readout supersession does not establish these.
- **Priority: P2** — Run extended idle, battery and thermal checks; collect exact additional firmware/phone compatibility reports.
- **Priority: P2** — Walk the phone setup with TalkBack and larger system fonts.

## Community

- **Priority: P2** — Add a second trusted human reviewer; then require independent/code-owner approval for owner-authored changes too.
- **Priority: P2** — Define a provider adapter before adding other assistants; preserve the tested Gemini baseline.

## Completed

- **Completed: v1.0.0.0 (2026-11-29)** — Fresh-photo handoff, named upper-right HUD, current captions, minimized command path, capture identity protection, isolated scenario driver and reproducible build/contribution tooling.
