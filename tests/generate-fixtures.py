#!/usr/bin/env python3
"""Generate local-only synthetic speech. No audio is downloaded or recorded."""
import argparse
import hashlib
import json
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PHRASES = ROOT / "tests/fixtures/phrases.json"


def run(command):
    subprocess.run(command, check=True, timeout=45)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--engine", choices=["auto", "say", "espeak-ng"], default="auto")
    parser.add_argument("--source-dir", type=Path, help="Use authorized visual/nonvisual/negated WAV or AIFF files instead of synthesis")
    parser.add_argument("--output-dir", type=Path, default=ROOT / "tests/android/assets")
    args = parser.parse_args()
    if not shutil.which("ffmpeg"):
        parser.error("ffmpeg is required to normalize fixture format")
    engine = args.engine
    if not args.source_dir and engine == "auto":
        engine = "espeak-ng" if shutil.which("espeak-ng") else "say" if sys.platform == "darwin" and shutil.which("say") else ""
    if not args.source_dir and (not engine or not shutil.which(engine)):
        parser.error("Choose an installed TTS engine, or pass --source-dir with authorized source recordings")
    phrases = json.loads(PHRASES.read_text())
    args.output_dir.mkdir(parents=True, exist_ok=True)
    records = []
    with tempfile.TemporaryDirectory(prefix="glassbridge-fixtures-") as temporary:
        temp = Path(temporary)
        for name, phrase in phrases.items():
            if args.source_dir:
                candidates = [args.source_dir / (name + ext) for ext in (".wav", ".aiff", ".aif")]
                source = next((p for p in candidates if p.is_file()), None)
                if source is None:
                    parser.error(f"Missing authorized source for {name} in {args.source_dir}")
            elif engine == "say":
                source = temp / f"{name}.aiff"
                run(["say", "-v", "Samantha", "-o", str(source), phrase])
            else:
                source = temp / f"{name}.wav"
                run(["espeak-ng", "-v", "en-us", "-s", "160", "-w", str(source), phrase])
            output = args.output_dir / f"{name}.pcm"
            run(["ffmpeg", "-y", "-v", "error", "-i", str(source), "-af", "apad=pad_dur=1.5", "-ar", "16000", "-ac", "1", "-f", "s16le", str(output)])
            data = output.read_bytes()
            if len(data) < 3200 or len(data) % 2:
                raise SystemExit(f"Invalid normalized PCM fixture: {name}")
            records.append({"name": name, "phrase": phrase, "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(), "duration_seconds": len(data) / 32000})
            print(f"Generated local fixture: {name} ({len(data) / 32000:.2f}s)")
    manifest = {"engine": "authorized source files" if args.source_dir else engine, "sample_rate_hz": 16000, "channels": 1, "encoding": "PCM16LE", "fixtures": records, "distribution": "local-only; verify voice/recording rights before sharing"}
    (args.output_dir / "fixtures.generated.json").write_text(json.dumps(manifest, indent=2) + "\n")
    print("Generated audio is not a public release artifact. Rebuild the scenario driver to include it locally.")


if __name__ == "__main__":
    main()
