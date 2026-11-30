# Security reporting

Report vulnerabilities privately through
[GitHub private vulnerability reporting](https://github.com/thetangstr/GlassBridge/security/advisories/new).
This channel is enabled on the public repository. Do not include account data,
personal images, recordings or signing credentials in a public issue.

Security fixes target the latest published version. Older prototype and scenario
builds are development artifacts, not separately maintained release branches.
There is no guaranteed response-time SLA; the initial repository maintainer owns
triage and release decisions.

Security-relevant boundaries include Bluetooth/TCP transport, temporary read-only
photo URI grants, accessibility automation, microphone sharing, authentication
handoff, and isolation of test controls from production. The release is not a
claim of an independent security audit.

For non-sensitive hardening changes, open a normal issue or PR with affected
versions and a redacted reproduction.
