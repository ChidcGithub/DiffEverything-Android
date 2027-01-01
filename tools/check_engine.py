"""Audit the Rust workspace, the shipped ABIs and, optionally, a local desktop checkout."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import tomllib

ROOT = Path(__file__).resolve().parents[1]
ENGINE = ROOT / "engine"
ABIS = {"x86_64": "x86_64-linux-android", "arm64-v8a": "aarch64-linux-android"}
ELF_MACHINE = {"x86_64": 62, "arm64-v8a": 183}
# Changes to these files are the Android adapters and their build configuration.
PORT = {
    "Cargo.toml", "Cargo.lock", "crates/diff-cli/Cargo.toml", "crates/diff-cli/build.rs",
    "crates/diff-cli/src/link.rs", "crates/diff-cli/src/main.rs",
    "crates/diff-core/src/ocr.rs", "crates/diff-core/src/pdf_visual.rs",
}
MOBILE = "crates/diff-cli/src/mobile.rs"
DIRS = ("crates", "fixtures", "docs")
FILES = ("Cargo.toml", "Cargo.lock", "README.md", "LICENSE", "THIRD_PARTY_LICENSES.md")

def require(test, message):
    if not test:
        raise SystemExit(message)

def metadata():
    pin = json.loads((ENGINE / "upstream.json").read_text(encoding="utf8"))
    workspace = tomllib.loads((ENGINE / "Cargo.toml").read_text(encoding="utf8"))["workspace"]
    require(pin["version"] == workspace["package"]["version"], "Mismatched Rust version in upstream.json")
    require(re.fullmatch("[a-f0-9]{40}",pin["revision"]), "Invalid upstream commit")
    model = (ENGINE / "crates/diff-core/src/model.rs").read_text(encoding="utf8")
    codename = re.search(r'TOOL_CODENAME: &str = "([^"]+)"',model)[1]
    require(pin.get("codename")==codename,"Stale engine codename in upstream.json")
    require(f'" ({codename})"' in model, "Mismatched codename in TOOL_VERSION")
    lock = tomllib.loads((ENGINE / "Cargo.lock").read_text(encoding="utf8"))["package"]
    for item in workspace["members"]:
        member = tomllib.loads((ENGINE / item / "Cargo.toml").read_text(encoding="utf8"))["package"]
        versions = [p["version"] for p in lock if p["name"] == member["name"] and "source" not in p]
        require(versions == [pin["version"]], f"Stale Cargo.lock entry for {item}")
    require((ENGINE/"port/Cargo.lock").read_text(encoding="utf8")== (ENGINE/"Cargo.lock").read_text(encoding="utf8"),
            "Android lock changed. Run tools/sync_engine.py first.")
    return pin

def check_binary(data, pin, abi):
    require(abi in ABIS, f"Unsupported ABI: {abi}")
    require(data[:6] == b"\x7fELF\x02\x01" and int.from_bytes(data[18:20], "little") == ELF_MACHINE[abi],
            f"Unexpected ELF architecture for {abi}")
    version = f'{pin["version"]} ({pin["codename"]})'
    require(version.encode() in data, f"Stale engine version in {abi}, expected {version}")
    # Match the dedicated Rust build ID, independent of how LLVM encodes the
    # short commit used by --version. Verify the entire upstream revision.
    rev = pin["revision"]
    prefix = b"\0DiffEverything/Android/v1:"
    expected = f'{ABIS[abi]}:{pin["version"]}:{rev[:12]}:{rev}'.encode()
    start = data.find(prefix)
    require(start >= 0, f"Missing Android engine build ID in {abi}. Rebuild with tools/native.py.")
    start += len(prefix)
    require(data.startswith(expected + b"\0", start),
            f"Mismatched engine build ID in {abi}, expected {expected!r}, got {data[start:start+len(expected)]!r}")

def check_desktop(path, pin):
    def git(*args):
        return subprocess.check_output(["git","-C",path,*args]).decode("utf8").strip()
    require(git("rev-parse","HEAD") == pin["revision"], "Desktop checkout and engine/upstream.json point at different commits")
    require(not git("status","--porcelain","--untracked-files=no","--",*DIRS,*FILES),
            "Desktop engine has uncommitted edits. Check its changes before comparing releases.")
    # An archive and a Windows checkout may use different line endings. Use
    # Git's classification so extensionless licenses work and -text stays exact.
    entries = git("ls-files","--eol","-z","--",*DIRS,*FILES).strip("\0").split("\0")
    text_files = set()
    upstream = set()
    for entry in entries:
        attrs, name = entry.split("\t",1)
        upstream.add(name)
        if attrs.startswith("i/lf ") and "attr/-text" not in attrs:
            text_files.add(name)
    local = {f.relative_to(ENGINE).as_posix() for d in DIRS for f in (ENGINE/d).rglob("*") if f.is_file()} | set(FILES)
    missing = upstream - local
    extra = local - upstream
    require(not missing and extra == {MOBILE}, f"Unexpected source tree changes: missing={missing}, extra={extra}")
    def same(name):
        a,b = ((base / name).read_bytes() for base in (path,ENGINE))
        return a == b or (name in text_files and
                          a.replace(b"\r\n",b"\n") == b.replace(b"\r\n",b"\n"))
    edits = {name for name in upstream if not same(name)}
    require(not (edits-PORT), f"Unexpected changes outside the mobile adapters: {sorted(edits-PORT)}")
    print(len(upstream-edits),"matching files,",len(edits),"adapter files to review, one Android-only module")
    for name in sorted(edits):
        print("  ",name)

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--desktop", type=Path, help="Local Git checkout at the pinned commit")
    parser.add_argument("--sources-only",action="store_true",help="Skip prebuilt ARM64 and x86_64 checks")
    args = parser.parse_args()
    pin = metadata()
    print(pin["version"],pin["codename"],pin["revision"])
    if args.desktop:
        check_desktop(args.desktop.resolve(),pin)
    if not args.sources_only:
        for abi in ("arm64-v8a","x86_64"):
            binary = ROOT / "app/src/main/jniLibs" / abi / "libdiff.so"
            check_binary(binary.read_bytes(),pin,abi)
            print(abi, "OK")
