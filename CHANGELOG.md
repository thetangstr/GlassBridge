# Changelog

## [1.0.0.0] - 2026-11-29

- Establish GlassBridge as a Gemini-focused developer preview for Rokid glasses and an Android phone.
- Capture on-demand glasses photos and hand them to the signed-in Gemini app, with descriptions and a verified transition to Live.
- Display a named upper-right Gemini Live indicator and current response captions at the bottom of the glasses HUD.
- Bind photos, HUD updates, camera callbacks and handoffs to capture IDs so superseded requests cannot close a newer camera capture.
- Recover requested Gemini handoffs when the phone notification shade is expanded.
- Prepare contributor guidance, code-owner routing, issue templates and a maintainer-led review/release policy.
- Add a local speech-command path for minimized-state photo requests, under active device validation.
- Add an independent scenario driver, production/test variant separation, host framing checks, pinned Gradle builds and CI gates.
- Disable the unauthenticated TCP fallback by default and remove automatic standalone debug-camera-image writes.

Initial Gemini release for the recorded Rokid RG-glasses / Pixel development pair. See docs/DEVICE_VALIDATION.md for the passing device scenarios, wearer acceptance and checks not run. Other devices and native interruption/call recovery are not certified.

- Guard glasses foreground-service startup until Nearby devices permission is granted, and keep denied-permission setup visible.
- Package a matched production APK pair with a maintained release signing identity, checksums and public certificate fingerprint.
