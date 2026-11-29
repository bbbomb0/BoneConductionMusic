"""Build the device-specific arm64 PCM writer without distributing a ROM library."""
import argparse
import hashlib
from pathlib import Path
import platform
import subprocess

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--ndk", required=True, type=Path)
parser.add_argument("--tinyalsa", required=True, type=Path,
                    help="libtinyalsa.so from the target ROM; used only for linking")
parser.add_argument("--output", required=True, type=Path)
args = parser.parse_args()
host = {"Windows": "windows-x86_64", "Linux": "linux-x86_64", "Darwin": "darwin-x86_64"}[platform.system()]
compiler = args.ndk / "toolchains/llvm/prebuilt" / host / "bin" / ("clang++.exe" if platform.system() == "Windows" else "clang++")
source = Path(__file__).resolve().parents[1] / "app/src/main/cpp/pcm_streamer.cpp"
for required in (compiler, source, args.tinyalsa):
    if not required.is_file():
        parser.error(f"File not found: {required}")
args.output.parent.mkdir(parents=True, exist_ok=True)
command = [str(compiler), "--target=aarch64-linux-android29", "-O2", "-fPIE", "-pie",
           "-fno-exceptions", "-fno-rtti", "-static-libstdc++", "-Wl,-z,max-page-size=16384",
           str(source), str(args.tinyalsa.resolve()), "-o", str(args.output.resolve())]
subprocess.run(command, check=True)
print(f"BUILT={args.output.resolve()}")
print(f"SHA256={hashlib.sha256(args.output.read_bytes()).hexdigest()}")
print("The shipped asset was not replaced unless explicitly selected as --output.")
