"""Build HDiffPatch executables for the two 64-bit Android ABIs.

Compression sources are pinned to the HDiffPatch5 submodules. Use the same
Zstandard sources as the vendored Cargo.lock, reusing Cargo's cache if present.
"""
from pathlib import Path
import hashlib, os, shutil, subprocess, sys, tarfile
from native import ROOT, SDK, NDK, ABIS, EXE

CM = Path(os.environ.get("ANDROID_CMAKE", SDK / "cmake" / "3.22.1" / "bin"))
WORK = ROOT / "work/hdiff"
LIBS = ROOT / "app/src/main/jniLibs"
NOTICES = ROOT / "app/src/main/assets/licenses"
WORK.mkdir(parents=True, exist_ok=True)
PINS = {
    "HDiffPatch": ("v5.1.3","435c46447e7a1ace0327b67da2ec50a06e7f02d19960a182b493ff2e3f91c2b0"),
    "bzip2": ("fbc4b11da543753b3b803e5546f56e26ec90c2a7","aace791c1ca4ed458955e26a2bed649a6d850b966984560e9b9b08055cb88230"),
    "libmd5": ("51edeb63ec3f456f4950922c5011c326a062fbce","440772f4281d375442c5a5e7b01e6a8bab63f81c1b7a85abfc37e1d6ace891ce"),
    "xxHash": ("e626a72bc2321cd320e953a0ccf1584cad60f363","34e71c085636fbc1726482996d92719d0a16e6a6097970ecf2990a27b3821162"),
    "lzma": ("44809544b95bbf2dccec75d954657ff76fc349ff","199f01be1cd162c910fd265a0ba4543a8c5fe7e1edc3d991dcb8aed50d58cd31"),
    "zstd": ("zstd-sys-2.2.0+zstd.1.6.0","c3f4089cda6dda4dc43c43dd9f8964140064fd2f752f3da46c3a483c3c175160")
}

def sources(name, rev, digest):
    archive = WORK / (name + ".tar.gz")
    url = f"https://codeload.github.com/sisong/{name}/tar.gz/{rev}"
    if name == "HDiffPatch":
        url = url.replace(rev,"refs/tags/"+rev)
    if name == "zstd":
        cache = Path(os.getenv("CARGO_HOME",Path.home()/".cargo")) / "registry/cache"
        archive = next(cache.glob("*/"+rev+".crate"),WORK/(rev+".crate"))
        url = f"https://static.crates.io/crates/zstd-sys/{rev}.crate"
    if not archive.is_file():
        tmp = archive.with_suffix(".part")
        subprocess.run(["curl","-fsSL","--retry","3",url,"-o",tmp],check=True)
        if hashlib.sha256(tmp.read_bytes()).hexdigest() != digest:
            raise ValueError(f"Checksum mismatch for {name}")
        tmp.replace(archive)
    if hashlib.sha256(archive.read_bytes()).hexdigest() != digest:
        raise ValueError(f"Checksum mismatch for {name}")
    with tarfile.open(archive) as t:
        folder = WORK / t.next().name.split("/")[0]
        if not folder.exists():
            t.extractall(WORK,filter="data")
    return folder/"zstd" if name=="zstd" else folder

paths = {name:sources(name,*pin) for name,pin in PINS.items()}
for key in ("HDiffPatch","xxHash","bzip2","zstd"):
    shutil.copyfile(paths[key]/"LICENSE",NOTICES/(key+".txt"))
(NOTICES/"libmd5.txt").write_text((paths["libmd5"]/"md5.h").read_text(encoding="utf-8").split("*/")[0]+"*/\n",encoding="utf-8")
(NOTICES/"LZMA-SDK.txt").write_text("LZMA SDK · Igor Pavlov\nPublic domain\nhttps://www.7-zip.org/sdk.html\n",encoding="utf-8")
for abi in sys.argv[1:] or ABIS:
    if abi not in ABIS: raise ValueError(abi)
    build = WORK / ("build-" + abi)
    subprocess.run([CM/("cmake"+EXE), "-S",ROOT/"tools/hdiff","-B",build,"-G","Ninja",
        "-DCMAKE_MAKE_PROGRAM="+str(CM/("ninja"+EXE)),
        "-DCMAKE_TOOLCHAIN_FILE="+str(NDK/"build/cmake/android.toolchain.cmake"),
        "-DANDROID_ABI="+abi,"-DANDROID_PLATFORM=android-26","-DANDROID_STL=c++_static",
        "-DCMAKE_BUILD_TYPE=Release",*[f"-D{k}={v.as_posix()}" for k,v in paths.items()]],check=True)
    subprocess.run([CM/("cmake"+EXE),"--build",build,"-j",os.getenv("DE_JOBS","8")],check=True)
    for tool in ("hdiffz","hpatchz"):
        dst = LIBS/abi/("lib"+tool+".so")
        dst.parent.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(build/tool,dst)
        print(abi,dst.name,dst.stat().st_size)
