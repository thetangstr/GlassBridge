# Architecture and trust boundaries

The project currently consists of two Android apps, a shared Java protocol, and a small optional ADB helper. It deliberately does not bundle or replace the Gemini app.

## Glasses

`GeminiTriggerService` listens for Rokid hardware AI gestures and maintains a Bluetooth SPP control link. `LiveSessionActivity` provides a black waveguide-friendly HUD, a named upper-right state indicator, and bottom captions. `HeadlessCameraCapture` uses Camera2/ImageReader without a preview surface. A requested JPEG is sent to the phone; capture should stop between photos.

Rokid firmware and its stock assistant can emit another Bluetooth hands-free trigger at the same time. Those signals are competing entry paths, not proof that Gemini Live is ready. Readiness must be confirmed by the phone helper.

## Phone

`GeminiBridgeService` receives glasses frames and coordinates a session generation. `SnapshotProvider` serves a cached photo through a private provider and temporary read-only URI grants. `SnapshotHandoffActivity` asks Android to dismiss an already-trusted keyguard, prepares the Gemini app, and shares the image.

`GeminiAutoShareAccessibilityService` operates only within the selected Google app packages. It attaches/submits the photo question, observes the current reply, runs native Listen playback, opens Live, and confirms the Live control before sending the ready state. Current Live output is distinct from historical text-chat output; using the latter creates a one-turn caption lag.

`BackgroundVisualTrigger` is an on-device speech-command path for times when Gemini's caption nodes are not available. It requires API 33+ injected-PCM recognition support and an available English on-device model; older phones retain the foreground path. It must not silently use the phone microphone when the glasses route is unavailable, suppress Gemini's input, capture unrelated calls, or accept a callback from an obsolete session. Its supported behavior is determined by actual audio-sharing and device tests, not by API availability alone.

## Session and cancellation rules

- A newer session invalidates callbacks, photos and UI work from an older one.
- Reasserting the glasses HUD must not launch another phone handoff.
- Rapid duplicate gestures must not create duplicate submissions.
- A new user turn clears the old HUD text; progress labels must not cover a current response.
- Transport loss, denied permissions, locked authentication and recognition failure must produce a recoverable state.
- Tests must distinguish an active Android service from a working microphone, an attached photo, a current caption, and a useful model answer.

## Data boundaries

Bluetooth SPP carries control, JPEG and HUD frames. The framed protocol has a maximum payload length on reads. The legacy Wi-Fi TCP fallback is disabled by default and is an explicit developer-only option. It lacks its own peer authentication and encryption; Bluetooth remains the normal transport. Do not enable that receiver on an untrusted network.

The photo provider is private and grants access to the receiving app for the handoff. Gemini then processes the photo and conversation under the user's Google account and Google's policies. Keeping the bridge's protocol local does not make Gemini processing local.

## Testing boundary

A same-signature test bridge belongs only in the `scenario` variant. A separate driver avoids restarting the app that hosts the accessibility service. Production and release APKs must not contain the test bridge, synthetic fixture controls, or exported debug actions.
