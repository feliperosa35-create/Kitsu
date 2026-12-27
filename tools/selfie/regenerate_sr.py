#!/usr/bin/env python3
"""Regenerate the documented 1.8.2 synthetic SR weights with Rust 1.91.1.

Default behavior checks the committed data without modifying it. For future
experiments, --output writes the same verified bytes to a separate path.
Linux x86_64 host, pinned compiler, system libm (as used for the reference).
"""
import argparse
import hashlib
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
EXPECTED = "4773f3ba03494c033a7d0f17e47e6982ad45961184363b31f492153b6e8d3aac"
p = argparse.ArgumentParser(description=__doc__)
p.add_argument("--output", type=Path)
args = p.parse_args()
with tempfile.TemporaryDirectory(prefix="kitsu-sr-") as tmp:
    tmp = Path(tmp)
    binary = tmp / "train_sr"
    result = tmp / "sr32.bin"
    subprocess.run(["rustc", "+1.91.1", "-O", "--edition=2021",
                    str(ROOT / "tools/selfie/train_sr.rs"), "-o", str(binary)], check=True)
    subprocess.run([str(binary), str(result)], check=True)
    data = result.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    if len(data) != 633 * 4 or digest != EXPECTED:
        raise SystemExit(f"Different generator output: {len(data)} bytes, {digest}. Do not replace the release model.")
    if args.output:
        if args.output.exists():
            raise SystemExit("Refusing to overwrite an existing file.")
        args.output.write_bytes(data)
    else:
        if data != (ROOT / "native/foxycore/src/sr32.bin").read_bytes():
            raise SystemExit("Committed weights differ from verified regeneration.")
    print("Verified", digest, len(data), "bytes")
