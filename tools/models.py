"""Fetch pinned upstream model files. Nothing from this machine is uploaded."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import tarfile
import tempfile

ROOT = Path(__file__).resolve().parents[1]
EXPECTED = json.loads(Path(__file__).with_name("models.json").read_text())
SHERPA = "https://github.com/k2-fsa/sherpa-onnx/releases/download/"
ASR = ("https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/"
       "resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/")
BGE = "https://huggingface.co/Xenova/bge-small-zh-v1.5/resolve/75c43b069aac4d136ba6bc1122f995fedcfd2781/"
KWS = "sherpa-onnx-kws-zipformer-wenetspeech-3.3M-2024-01-01-mobile"

def digest(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()

def download(url, dest):
    subprocess.run(["curl", "--fail", "-L", "--proto", "=https", "--proto-redir", "=https",
                    "--retry", "3", "--retry-all-errors", "-o", str(dest), url], check=True)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Check existing models without downloading")
    parser.add_argument("--root", type=Path, default=ROOT / "models/deploy")
    args = parser.parse_args()
    root = args.root
    missing = []
    for name, expected in EXPECTED.items():
        f = root / name
        if not f.is_file() or digest(f) != expected:
            missing.append(name)
    if missing and args.check:
        raise SystemExit("Missing or modified files: " + ", ".join(missing))
    if "kws/keywords.txt" in missing:
        raise SystemExit("Restore models/deploy/kws/keywords.txt from Git.")
    root.mkdir(exist_ok=True, parents=True)
    with tempfile.TemporaryDirectory(dir=root) as tmp:
        archive = Path(tmp) / "kws.tar.bz2"
        for name in missing:
            print("Preparing", name, flush=True)
            f = root / name
            f.parent.mkdir(parents=True, exist_ok=True)
            target = Path(tmp) / "part"
            if name.startswith("kws/"):
                if not archive.exists():
                    download(SHERPA + "kws-models/" + KWS + ".tar.bz2", archive)
                with tarfile.open(archive, "r:bz2") as tar:
                    entry = tar.getmember(KWS + "/" + f.name)
                    if not entry.isfile() or entry.size > 8_000_000:
                        raise ValueError(name)
                    target.write_bytes(tar.extractfile(entry).read())
            elif name.startswith("asr/"):
                download(ASR + f.name, target)
            elif name.startswith("embedding/"):
                download(BGE + ("onnx/" if f.suffix == ".onnx" else "") + f.name, target)
            elif name == "vad/silero_vad.onnx":
                download(SHERPA + "asr-models/silero_vad.onnx", target)
            else:
                raise ValueError(name)
            if digest(target) != EXPECTED[name]:
                raise SystemExit("SHA-256 mismatch: " + name)
            target.replace(f)
    print("Verified", len(EXPECTED), "model files.")

if __name__ == "__main__":
    main()
