"""Sign and verify split and universal APKs. Keystore material never enters dist/."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import struct
import subprocess
import sys
import zipfile
from check_engine import check_binary, metadata
from versioning import code, current

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "app/build/outputs/apk/release"
DIST = ROOT / "dist"
SDK = Path(os.environ.get("ANDROID_HOME", ROOT / "work/sdk"))
TOOLS = SDK / "build-tools" / "37.0.0"
WIN = sys.platform == "win32"
SIGNER = TOOLS / ("apksigner.bat" if WIN else "apksigner")
ALIGN = TOOLS / ("zipalign.exe" if WIN else "zipalign")
KEYS = Path(os.environ.get("DIFFE_KEY_DIR", str(ROOT / ".private")))
KEY = KEYS / "diffeverything.p12"
PASS = KEYS / "password"
VARIANTS = ("arm64-v8a", "x86_64", "universal")
ALIAS = "diffeverything"
ENGINE = json.loads((ROOT / "engine/upstream.json").read_text(encoding="utf8"))

def run(*args, **kwargs):
    return subprocess.run([str(a) for a in args], check=True, **kwargs)

def initialize():
    if KEY.exists() or PASS.exists():
        if not (KEY.exists() and PASS.exists()):
            raise SystemExit("Incomplete signing material. Restore the existing key and password before continuing.")
        return
    KEYS.mkdir(mode=0o700,parents=True,exist_ok=True)
    if WIN:
        account = subprocess.check_output(["whoami"]).decode(errors="ignore").strip()
        run("icacls",KEYS,"/inheritance:r","/grant:r",account + ":(OI)(CI)F",stdout=subprocess.DEVNULL)
    with open(PASS,"x",encoding="ascii") as file:
        file.write(secrets.token_urlsafe(48))
    PASS.chmod(0o600)
    run("keytool","-genkeypair","-keystore",KEY,"-storetype","PKCS12","-storepass:file",PASS,
        "-alias",ALIAS,"-keyalg","RSA","-keysize","4096","-validity","14610","-dname","CN=DiffEverything Android")
    KEY.chmod(0o600)

def check_native(path,variant,detached=False):
    if not __debug__:
        raise SystemExit("Release validation requires Python assertions")
    with zipfile.ZipFile(path) as z:
        abis = VARIANTS[:2] if variant == "universal" else [variant]
        libs = {f"lib/{abi}/lib{tool}.so" for abi in abis for tool in ("diff","ocr","hdiffz","hpatchz","androidx.graphics.path")}
        assert {p for p in z.namelist() if p.startswith("lib/") and p.endswith(".so")} == libs
        for p in libs:
            content = z.read(p)
            source = ROOT / "app/src/main/jniLibs" / p[4:]
            if not detached and not p.endswith("libandroidx.graphics.path.so"):
                assert hashlib.sha256(source.read_bytes()).digest() == hashlib.sha256(content).digest(), p
            if p.endswith("/libdiff.so"):
                check_binary(content, ENGINE, p.split("/")[1])
            assert content[:6] == b"\x7fELF\x02\x01",p
            start, = struct.unpack_from("<Q",content,32)
            stride,count = struct.unpack_from("<HH",content,54)
            loads = []
            for n in range(count):
                t,flags,offset,virtual,_,filesz,memsz,alignment = struct.unpack_from("<IIQQQQQQ",content,start + n*stride)
                if t == 1:
                    assert alignment >= 16384 and (virtual-offset) % 16384 == 0,p
                    loads.append(alignment)
            assert loads,p
        assert "assets/tessdata/chi_sim.traineddata" in z.namelist()
        assert "assets/tessdata/eng.traineddata" in z.namelist()

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--init",action="store_true",help="Only for the initial local release")
    parser.add_argument("--verify-only",action="store_true")
    parser.add_argument("--detached",action="store_true",help="Verify split APKs against the universal one instead of local native objects")
    args = parser.parse_args()
    DIST.mkdir(exist_ok=True)
    if args.init: initialize()
    if not args.verify_only and not (KEY.exists() and PASS.exists()):
        raise SystemExit("Existing signing key required. For a new project, use --init once.")
    if not args.detached:
        metadata()
    version = current()
    expected_cert = (ROOT/"signer-sha256.txt").read_text().strip()
    if args.detached:
        with zipfile.ZipFile((DIST / f"DiffEverything-{version}-universal.apk") if args.verify_only else
                             OUTPUT / "app-universal-release-unsigned.apk") as archive:
            native = {p:hashlib.sha256(archive.read(p)).digest() for p in archive.namelist() if p.startswith("lib/") and p.endswith(".so")}
    sums = []
    cert = None
    for variant in VARIANTS:
        source = OUTPUT / f"app-{variant}-release-unsigned.apk"
        path = DIST / f"DiffEverything-{version}-{variant}.apk"
        if not args.verify_only:
            check_native(source,variant,args.detached)
            run(SIGNER,"sign","--ks",KEY,"--ks-key-alias",ALIAS,"--ks-pass","file:"+str(PASS),
                "--v4-signing-enabled","false","--out",path,source)
        check_native(path,variant,args.detached)
        package = run(TOOLS/("aapt2.exe" if WIN else "aapt2"),"dump","badging",path,
                      stdout=subprocess.PIPE).stdout.decode(errors="replace").splitlines()[0]
        assert "name='io.github.chidc.diffeverything'" in package, package
        assert f"versionCode='{code(version)}'" in package and f"versionName='{version}'" in package,package
        if args.detached:
            with zipfile.ZipFile(path) as archive:
                for p in archive.namelist():
                    if p.startswith("lib/") and p.endswith(".so"):
                        assert hashlib.sha256(archive.read(p)).digest() == native[p], p
        run(ALIGN,"-c","-P","16","4",path)
        report = run(SIGNER,"verify","--verbose","--print-certs","--min-sdk-version","26",path,
            stdout=subprocess.PIPE).stdout.decode()
        assert "Verified using v2 scheme (APK Signature Scheme v2): true" in report, report
        fingerprint = re.search("certificate SHA-256 digest: ([0-9a-f]+)",report).group(1)
        if args.detached or os.environ.get("GITHUB_ACTIONS") == "true":
            assert fingerprint == expected_cert, "Unexpected signing certificate"
        assert not cert or cert == fingerprint
        cert = fingerprint
        sums.append(hashlib.sha256(path.read_bytes()).hexdigest() + "  " + path.name)
        print(path.name, path.stat().st_size,"bytes, signed and 16 KiB aligned")
    checksum = "\n".join(sums) + "\n"
    if args.verify_only:
        assert (DIST/"SHA256SUMS.txt").read_text() == checksum
        assert (DIST/"certificate-sha256.txt").read_text().strip() == cert
    else:
        (DIST/"SHA256SUMS.txt").write_text(checksum, encoding="ascii",newline="\n")
        (DIST/"certificate-sha256.txt").write_text(cert+"\n", encoding="ascii")
    print(checksum)

if __name__ == "__main__": main()
