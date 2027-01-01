"""GitHub Actions release planning, isolated signing and publication."""
import base64
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile

from versioning import ROOT, VERSION_FILE, choose, code, current
from sync_engine import PIN, TRACKED, REMOTE

REPO = os.environ.get("GITHUB_REPOSITORY","ChidcGithub/DiffEverything-Android")
UPSTREAM = REMOTE.removeprefix("https://github.com/")
STATE = ["version.txt","engine/upstream.json","engine/port/Cargo.lock"]

def output(key,value):
    print(f"{key}={value}",flush=True)
    if target:=os.environ.get("GITHUB_OUTPUT"):
        with open(target,"a",encoding="utf8") as f:
            f.write(f"{key}={value}\n")

def read(*cmd):
    return subprocess.check_output(cmd,cwd=ROOT).decode().strip()

def run(*cmd,**kwargs):
    subprocess.run(cmd,cwd=ROOT,check=True,**kwargs)

def pin():
    return json.loads(PIN.read_text(encoding="utf8"))

def changed(tree,source):
    actual={e["path"]:e["sha"] for e in tree["tree"] if e["path"] in TRACKED}
    if tree.get("truncated") or set(actual)!=set(TRACKED):
        raise ValueError("Incomplete upstream Git tree")
    return actual!=source

def releases():
    return json.loads(read("gh","release","list","--repo",REPO,"--limit","100","--json","tagName,isDraft"))

def release_text(version, engine):
    """Use the engine pinned by this release, even when main has moved on."""
    rev = engine["revision"]
    title = f"DiffEverything Android {version} · Engine {engine['version']}"
    notes = (
        f"Bundles [DiffEverything {engine['version']} ({engine['codename']})]({REMOTE}/commit/{rev}) "
        f"at `{rev[:12]}`. Requires **64-bit Android 8.0 or later**.\n\n"
        "### Choose an APK\n\n"
        "- **arm64-v8a** for most Android phones and tablets.\n"
        "- **x86_64** for Intel or AMD emulators and compatible devices.\n"
        "- **universal** includes both architectures. Choose it if you are unsure.\n\n"
        "Install over your existing copy to keep your snapshots and comparison history. "
        "Check the APK against `SHA256SUMS.txt` and the signing certificate against "
        f"[the published fingerprint](https://github.com/{REPO}/blob/v{version}/signer-sha256.txt).\n\n"
        f"[User guide](https://github.com/{REPO}#readme) · "
        f"[Build instructions](https://github.com/{REPO}/blob/main/docs/BUILD.md)\n"
    )
    return title, notes

def plan():
    ref=os.environ["GITHUB_REF"]
    if ref.startswith("refs/tags/"):
        tag=ref.removeprefix("refs/tags/")
        run("git","merge-base","--is-ancestor","HEAD","origin/main")
        base=read("git","show","origin/main:version.txt")
        target=choose(base,tag)
        mode="tag"
    elif ref=="refs/heads/main":
        mode=os.environ.get("RELEASE_MODE") or "sync"
        if mode not in ("sync","bump","build"):
            raise ValueError("Invalid mode")
        base=current()
        if mode=="sync":
            tree=json.loads(read("gh","api",f"repos/{UPSTREAM}/git/trees/main"))
            if not changed(tree,pin()["source"]):
                print("No engine changes. Documentation and social preview commits are ignored.")
                output("build","false")
                return
            previous=pin()
            # Fetch the public upstream without passing any GitHub credentials to Cargo.
            env={k:v for k,v in os.environ.items() if k not in {"GH_TOKEN","GITHUB_TOKEN"}}
            run(sys.executable,"tools/sync_engine.py","--update",env=env)
            if previous["source"]==pin()["source"]:
                output("build","false")
                return
        target=base if mode=="build" else choose(base)
        tag="v"+target
    else:
        raise ValueError("Only main and vM.m.p tags may run this workflow")
    if mode!="build" and any(r["tagName"]==tag and not r["isDraft"] for r in releases()):
        print(tag,"was already published. Leaving its signed assets unchanged.")
        output("build","false")
        return
    VERSION_FILE.write_text(target+"\n",encoding="utf8",newline="\n")
    output("build","true")
    output("tag",tag)
    output("mode",mode)
    print("versionCode",code(target),"engine",pin()["version"],pin()["revision"])

def sign():
    # This step runs on a new runner with unsigned APKs. No Gradle or Rust code is run here.
    if not os.environ.get("RUNNER_TEMP"):
        raise SystemExit("A temporary runner directory is required")
    with tempfile.TemporaryDirectory(dir=os.environ["RUNNER_TEMP"]) as folder:
        path=Path(folder)
        key=base64.b64decode(os.environ.pop("ANDROID_KEYSTORE_BASE64"),validate=True)
        password=os.environ.pop("ANDROID_KEYSTORE_PASSWORD")
        if not key or not password:
            raise ValueError("Missing Android release key")
        (path/"diffeverything.p12").write_bytes(key)
        (path/"password").write_text(password,encoding="utf8")
        for f in path.iterdir():
            f.chmod(0o600)
        run(sys.executable,"tools/release.py","--detached",env=dict(os.environ, DIFFE_KEY_DIR=folder))
    run(sys.executable,"tools/release.py","--detached","--verify-only")

def publish():
    tag = os.environ["RELEASE_TAG"]
    mode = os.environ["RELEASE_MODE"]
    version = current()
    if "v"+version!=tag or mode not in ("tag","bump","sync"):
        raise ValueError("Invalid release metadata")
    docs = releases()
    if any(r["tagName"]==tag and not r["isDraft"] for r in docs):
        raise SystemExit(f"{tag} has already been published")
    assets=[ROOT/"dist"/f"DiffEverything-{version}-{abi}.apk" for abi in ("arm64-v8a","universal","x86_64")]
    assets += [ROOT/"dist"/"SHA256SUMS.txt",ROOT/"dist"/"certificate-sha256.txt"]
    if not all(f.is_file() and f.stat().st_size for f in assets):
        raise SystemExit("Incomplete release artifact")
    if assets[-1].read_text().strip() != (ROOT/"signer-sha256.txt").read_text().strip():
        raise SystemExit("Unexpected public release certificate")
    manifest={path.name:hashlib.sha256(path.read_bytes()).hexdigest() for path in assets[:3]}
    lines=assets[-2].read_text(encoding="ascii").splitlines()
    if len(lines)!=3 or sorted(lines)!=sorted(f"{digest}  {name}" for name,digest in manifest.items()):
        raise SystemExit("Release APKs do not match the signed build's checksums")
    run("git","config","user.name","github-actions[bot]")
    run("git","config","user.email","41898282+github-actions[bot]@users.noreply.github.com")
    run("git","fetch","origin","refs/heads/main:refs/remotes/origin/main","--tags")
    head = read("git","rev-parse","HEAD")
    main = read("git","rev-parse","origin/main")
    if mode=="tag":
        if read("git","rev-parse",f"refs/tags/{tag}^{{commit}}")!=head:
            raise SystemExit("The tag moved during the build")
        # An explicit release tag may point at a previous main commit. Only update
        # version.txt on the tip, without moving the tag or rolling back other files.
        run("git","merge-base","--is-ancestor",head,main)
        built_engine=pin()
        if built_engine!=json.loads(read("git","show","HEAD:engine/upstream.json")):
            raise SystemExit("The release tag and the built engine differ")
        latest=read("git","show","origin/main:version.txt")
        if code(latest)>code(version):
            raise SystemExit("A newer Android release was already committed")
        files=[]
        if latest!=version:
            # Replace only the generated version override before switching.
            VERSION_FILE.write_bytes(subprocess.check_output(["git","show","HEAD:version.txt"],cwd=ROOT))
            run("git","switch","--detach",main)
            VERSION_FILE.write_text(version+"\n",encoding="utf8",newline="\n")
            files=["version.txt"]
    else:
        if head!=main:
            raise SystemExit("main advanced during this build. Re-run sync against the new tip.")
        files=STATE
    if files:
        run("git","add","--",*files)
    edits = bool(files and read("git","diff","--cached","--name-only","--",*files))
    if edits:
        run("git","commit","-m",f"Release Android {version} with DiffEverything {pin()['version']}","--",*files)
    if mode=="tag":
        if edits:
            run("git","push","origin","HEAD:refs/heads/main")
    else:
        run("git","tag",tag)
        run("git","push","--atomic","origin","HEAD:refs/heads/main","refs/tags/"+tag)
    engine = json.loads(read("git","show",tag+":engine/upstream.json"))
    title,notes=release_text(version,engine)
    notes_path=ROOT/"dist/release-notes.md"
    notes_path.write_text(notes,encoding="utf8")
    if not any(r["tagName"]==tag and r["isDraft"] for r in docs):
        run("gh","release","create",tag,"--repo",REPO,"--verify-tag","--draft","--title",title,"--notes-file",notes_path)
    run("gh","release","upload",tag,"--repo",REPO,*assets,"--clobber")
    uploaded=json.loads(read("gh","release","view",tag,"--repo",REPO,"--json","assets"))["assets"]
    if {item["name"]:item["size"] for item in uploaded}!={path.name:path.stat().st_size for path in assets}:
        raise SystemExit("Draft assets are incomplete. Re-run the workflow for the existing tag.")
    for item in uploaded:
        if item["name"] in manifest and item.get("digest") and item["digest"]!="sha256:"+manifest[item["name"]]:
            raise SystemExit("GitHub reported a different artifact checksum")
    run("gh","release","edit",tag,"--repo",REPO,"--draft=false","--latest","--title",title,"--notes-file",notes_path)

if __name__=="__main__":
    {"plan":plan,"sign":sign,"publish":publish}[sys.argv[1]]()
