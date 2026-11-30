# GlassBridge UX review

Status: source changes complete; device visual and interaction verification required before release.

This review applies native Android design and accessibility principles to the phone companion and the Rokid waveguide HUD. It does not certify Gemini's own UI, the private app-to-app automation contract, or untested hardware. The independent community project is called **GlassBridge**; the glasses indicator names the active service **Gemini Live**.

## Core experience

The product starts from the glasses' AI temple gesture. A still photo is captured, handed to the signed-in Gemini app, described, and followed by a Live conversation. A refresh temporarily leaves Live for another photo handoff. It is not a continuous video feed. The readiness cue must follow verified Live controls, not merely a Bluetooth connection.

The phone companion has three responsibilities: explain setup, report readiness honestly, and provide recovery. The glasses should show only the service identity, useful progress/recovery information, and current captions, leaving the central field of view black/transparent.

## Findings and changes

| Finding | Severity | Change |
|---|---|---|
| Developer frame counters and configuration dominated the phone screen | Medium | Readiness card, clear setup actions, and a three-step photo-conversation explanation lead; diagnostics and preferences are collapsed |
| A connected transport could be mistaken for an active Live conversation | High | Phone heading says “Glasses connected”; only the verified readiness state produces the filled Gemini Live indicator on glasses |
| The phone's old primary action waited for a frame without reopening the stopped camera | High | “Refresh glasses photo” uses the supported capture-request API and is enabled only during an active glasses session; first start remains a temple gesture |
| Fresh installs could start the foreground bridge before Bluetooth grants, or minimize during setup | High | Startup waits for Bluetooth permission; new installs keep setup visible; an existing explicit minimize preference is honored only after setup requirements are satisfied |
| The bottom-center LIVE marker did not identify the provider | Medium | “Gemini Live” is fixed in the upper-right; captions remain at the bottom |
| Link loss left the previous ready indication visible | High | Disconnection clears live readiness, closes the local camera capture, and explains reconnection |
| Failed camera start could leave an unusable camera object in place | High | A subsequent trigger retries when the capture reports that it needs restart; permission and camera failures receive actionable HUD copy |
| A capture could remain in an indefinite progress state | Medium | A local 12-second capture watchdog closes the camera and gives a retry instruction; it does not bypass camera privacy or wear policy |
| Invisible compatibility caption markers could be treated as visible content | Medium | Zero-width clear markers are ignored as caption text |
| Preview and diagnostics appeared as continuous-stream UI | Medium | Preview is explicitly the latest still photo, hidden until requested, and decoded only when shown and changed |
| The title could imply an official partnership | Medium | GlassBridge community branding with a plain independent-project footer |

## Visual system

- Phone: dark navy background, slightly lifted surfaces, restrained blue actions, green connection state, amber setup/recovery state. Body text uses a readable native sans serif; monospace is reserved for diagnostics.
- Primary controls: 48 dp minimum height, explicit action labels, no color-only readiness information. Collapsed sections announce expanded/collapsed state. The latest-photo image has an accessibility description.
- HUD: pure black background, small subdued green service identity at the upper-right, brighter green captions in no more than three lines near the lower edge. No camera preview. Ordinary captions fade; photo answers remain during readout and then follow the existing readiness/fade behavior.
- Existing Android permission settings and the device's authentication requirements remain intact. Setup copy describes why microphone access is needed; a permission grant is not represented as proof that background recognition works.

## Release verification

The root device-validation process owns installation and end-to-end testing. The following must be checked on actual devices after the source change:

1. First install with Bluetooth denied, granted, and permanently denied; no foreground-service crash or automatic dismissal of setup.
2. Microphone denied: clear permission row and setup action; temple-driven behavior must not be falsely labeled broken merely because background voice requests are unavailable.
3. Helper disabled and re-enabled, while preserving every other accessibility service.
4. Phone portrait layout at default and larger system font sizes; all controls reachable with TalkBack and no clipped labels or overlapping status bars.
5. HUD in the lens, including the upper-right Gemini Live identity, a three-line answer, an interrupted/new user turn, fade timing, and pure-black central field.
6. Camera denied/privacy-blocked/asleep: truthful recovery text; the next permitted worn-device request retries successfully.
7. Transport disconnect/reconnect: no stale ready indication and no stale caption presented as a new reply.
8. Refresh button from an active session and disabled state before any temple-triggered session.
9. The “Pause bridge” control's precise effect on an existing Gemini Live call must be documented and verified by the core flow tests. The phone UI must not imply that stopping only this bridge necessarily ends Gemini's separate call.
10. Any minimized/screen-off claim must match the core recognizer's actual device results, including microphone routing and interference with Gemini's audio.

## Evidence limits

The pre-change screenshot confirms the requested upper-right provider label and unobstructed center. Source review verifies the new hierarchy and control labels. No new phone screenshot, font-scale measurement, TalkBack walk-through, camera-policy retry, or worn-lens readability claim is made by this review alone. Those remain unverified checks, not assumed passes. The maintainer accepted them as documented first-release follow-ups; see RELEASING.md.


## Subsequent worn-device acceptance

The wearer confirmed on November 29 that the final normal preview build gives a
fresh description and current captions after a spoken minimized-state request,
and that the upper-right Gemini Live label is readable. This resolves the specific
worn-label readability gate for this development pair. It does not establish
large-font/TalkBack behavior, all lighting conditions or native conversational
interruption. See DEVICE_VALIDATION.md for exact artifact hashes and scope.
