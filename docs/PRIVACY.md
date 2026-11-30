# Privacy and data handling

The bridge uses the glasses camera and microphone/speaker route to help the user interact with Gemini. It does not need the Pixel's screen to be shared with Gemini for the snapshot flow.

## What is processed

- A requested photo travels from the glasses to the phone, then to the official Gemini app through a temporary read-only content URI.
- The accessibility helper can read and operate the configured Google app windows. It uses current user/output captions to coordinate requests and display responses.
- The background command listener uses Android's on-device speech recognizer. Its PCM pipe is intended for transient processing, not an audio recording archive.
- Gemini processes the conversation and attached photos under the user's Google account. Review Google's [Gemini Apps Privacy Hub](https://support.google.com/gemini/answer/13594961) and the settings in the Gemini app.

## Local files and diagnostics

The current provider caches snapshot files and prunes old entries during subsequent handoffs. That is not an immediate-delete guarantee. The normal camera path no longer writes a standalone debug frame. Diagnostic logs and cached handoff photos can still contain sensitive details; review and clear them before sharing a device or publishing a report.

Never upload raw device dumps, account screens, captured photographs, audio recordings, pairing addresses, or a private handoff memo with a public issue. Use a synthetic scene where possible. The repository ignores common local media and dump outputs to reduce accidental publication, but `.gitignore` is not a privacy review.

## Authentication

The app uses Android's normal keyguard-dismissal API. Extend Unlock may permit a handoff without a new PIN/fingerprint when the phone is already trusted. When Android requires strong authentication, the app must wait for it. The project does not disable the screen lock or implement an authentication bypass.

## Networking

Bluetooth pairing and the external Google app are separate trust boundaries. A legacy TCP camera/control receiver remains as an explicit developer option, disabled by default. It lacks its own peer authentication/encryption and must not be exposed to an untrusted network.

There is no project telemetry or analytics SDK in the reviewed Java sources. Android, Google, Rokid and build tools may have their own data practices.
