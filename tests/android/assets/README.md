# Local speech fixtures

Generated PCM is deliberately excluded from version control and release artifacts.
Run `python3 tests/generate-fixtures.py` from the repository root, or supply WAV/AIFF
recordings using `--source-dir`. The generator converts them to mono, 16 kHz,
signed little-endian PCM16 and appends silence for deterministic end-of-speech.

Only the separately built local scenario-test APK contains these local fixtures.
Do not publish that APK or generated audio without checking the chosen voice or
recording's redistribution rights.
