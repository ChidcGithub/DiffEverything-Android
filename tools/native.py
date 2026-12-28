"""Build the original CLI as a PIE installed by Android in nativeLibraryDir."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys
from check_engine import metadata

ROOT = Path(__file__).resolve().parent.parent
SDK = Path(os.environ.get("ANDROID_HOME", os.environ.get("ANDROID_SDK_ROOT", ROOT/"work/sdk")))
NDK = Path(os.environ.get("ANDROID_NDK_HOME", SDK / "ndk" / "25.1.8937393"))
HOST = {"win32": "windows-x86_64", "darwin": "darwin-x86_64", "linux": "linux-x86_64"}[sys.platform]
BIN = NDK / "toolchains" / "llvm" / "prebuilt" / HOST / "bin"
ABIS = {"x86_64": "x86_64-linux-android", "arm64-v8a": "aarch64-linux-android"}
EXE = ".exe" if sys.platform == "win32" else ""
TARGET_DIR = ROOT / "engine" / "target"

def build(abi, args):
    triple = ABIS[abi]
    arch = triple.replace("-", "_")
    flags = "--target=" + triple + "26"
    env = os.environ.copy()
    source = metadata()
    env["DE_ANDROID_UPSTREAM_REVISION"] = source["revision"][:12]
    env["PATH"] = str(BIN) + os.pathsep + env["PATH"]
    env["CC_" + arch] = str(BIN / ("clang" + EXE))
    env["CXX_" + arch] = str(BIN / ("clang++" + EXE))
    env["AR_" + arch] = str(BIN / ("llvm-ar" + EXE))
    env["RANLIB_" + arch] = str(BIN / ("llvm-ranlib" + EXE))
    env["CFLAGS_" + arch] = flags + " -fPIC"
    env["CXXFLAGS_" + arch] = flags + " -fPIC"
    env["CARGO_TARGET_" + arch.upper() + "_LINKER"] = str(BIN / ("clang" + EXE))
    env["CARGO_TARGET_" + arch.upper() + "_RUSTFLAGS"] = (
        f"-C link-arg={flags} -C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,relro,-z,now"
    )
    env["CARGO_TARGET_DIR"] = str(TARGET_DIR)
    if args.openssl:
        env["OPENSSL_DIR"] = str(Path(args.openssl).absolute() / abi)
        env["OPENSSL_STATIC"] = "1"
    cmd = ["cargo", "build", "-p", "diff-cli", "--target", triple, "--profile", "mobile", "--locked",
           "--features", "full" if not args.local else "syntax-full,pdf-report,pdf-fallback,linked-input"]
    if args.offline:
        cmd.append("--offline")
    subprocess.run(cmd, cwd=ROOT / "engine", env=env, check=True)
    exe = TARGET_DIR / triple / "mobile" / "diff-everything"
    dst = ROOT / "app" / "src" / "main" / "jniLibs" / abi / "libdiff.so"
    dst.parent.mkdir(exist_ok=True, parents=True)
    shutil.copyfile(exe, dst)
    subprocess.run([BIN / ("llvm-readelf" + EXE), "-d", dst], check=True)
    print(abi, dst, dst.stat().st_size)

if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--abi", action="append", choices=ABIS)
    p.add_argument("--openssl", default=str(ROOT / "work" / "openssl"))
    p.add_argument("--offline", action="store_true")
    p.add_argument("--local", action="store_true", help="Development build without SMB/WebDAV/SFTP")
    args = p.parse_args()
    for abi in args.abi or ABIS:
        build(abi, args)
