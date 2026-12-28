"""Build the offline OCR child process against Tesseract and Leptonica."""
from native import ROOT, BIN, SDK, NDK, ABIS, EXE
import subprocess
import os
import shutil
import hashlib
import sys
import tarfile
from pathlib import Path

CM = Path(os.environ.get("ANDROID_CMAKE", SDK / "cmake" / "3.22.1" / "bin"))
work = ROOT / "work"
work.mkdir(parents=True, exist_ok=True)
for filename, src, sha in [
    ("lept.tgz", "l/leptonlib/leptonlib_1.86.0.orig.tar.gz", "b4447faf61a8786a9b211d58d4103d85d47fd3a5dd418d5a6bc525d41db54ccc"),
    ("tess.tgz", "t/tesseract/tesseract_5.5.4.orig.tar.gz", "a8dbf8b8c8ee427ff6ad1d99116502feaf59440af1adb893caf60a6576826cf4"),
]:
    arc = work / filename
    if not arc.exists():
        subprocess.run(["curl", "-fLsS", "--retry", "3", "https://deb.debian.org/debian/pool/main/" + src, "-o", arc],check=True)
    if hashlib.sha256(arc.read_bytes()).hexdigest() != sha:
        raise ValueError(f"Checksum mismatch {arc}")
    with tarfile.open(arc) as t:
        if not (work / "ocr" / t.next().name / "CMakeLists.txt").exists():
            t.extractall(work / "ocr", filter="data")

for abi in sys.argv[1:] or ABIS:
    assert abi in ABIS
    build = work / ("ocr-" + abi)
    subprocess.run([CM / ("cmake" + EXE), "-S", ROOT / "tools" / "ocr", "-B", build, "-G", "Ninja",
                    "-DCMAKE_MAKE_PROGRAM=" + str(CM / ("ninja" + EXE)), "-DANDROID_ABI=" + abi,
                    "-DANDROID_PLATFORM=android-26", "-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_static",
                    "-DCMAKE_TOOLCHAIN_FILE=" + str(NDK / "build/cmake/android.toolchain.cmake")], check=True)
    subprocess.run([CM / ("ninja" + EXE), "-C", build, "-j", os.getenv("DE_JOBS","8"), "ocr"], check=True)
    out = ROOT / "app/src/main/jniLibs" / abi
    out.mkdir(parents=True,exist_ok=True)
    shutil.copyfile(build / "libocr.so",out / "libocr.so")
