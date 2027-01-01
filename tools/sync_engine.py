"""Materialize the pinned desktop workspace and apply the Android-only changes."""
import argparse
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import tomllib
import zipfile

from check_engine import ENGINE, ROOT, FILES, DIRS, MOBILE, require

PORT = ENGINE / "port"
PIN = ENGINE / "upstream.json"
REMOTE = "https://github.com/ChidcGithub/DiffEverything"
WORK = ROOT / "work"
TRACKED = ("Cargo.lock", "Cargo.toml", "LICENSE", "THIRD_PARTY_LICENSES.md", "crates")

def git(repo, *args):
    return subprocess.check_output(["git","-C",repo,*args]).decode("utf8").strip()

def source_tree(repo, rev):
    raw = git(repo, "ls-tree",rev,"--",*TRACKED)
    tree = {line.split()[3]:line.split()[2] for line in raw.splitlines()}
    require(set(tree) == set(TRACKED), "Incomplete upstream tree")
    return tree

def fetch(ref):
    """An isolated bare cache leaves any existing desktop checkout untouched."""
    path = WORK / "desktop.git"
    if not path.exists():
        subprocess.run(["git","init","--quiet","--bare",str(path)],check=True)
    if ref == "main" or subprocess.run(["git","-C",path,"cat-file","-e",ref+"^{commit}"],
                                        stderr=subprocess.DEVNULL).returncode:
        subprocess.run(["git","-C",path,"-c","http.version=HTTP/1.1","fetch","--no-tags","--depth=1",REMOTE+".git",ref],check=True)
        return path, git(path,"rev-parse","FETCH_HEAD")
    return path,ref

def same(a,b):
    data = a.read_bytes()
    original = b.read_bytes()
    return data == original or (b"\x00" not in data and
        data.replace(b"\r\n",b"\n") == original.replace(b"\r\n",b"\n"))

def write_if_changed(source,target):
    if target.is_file() and same(source,target):
        return
    target.parent.mkdir(parents=True,exist_ok=True)
    shutil.copyfile(source,target)

def update_tree(source, dest, backup, existing, incoming):
    """Preserve the old generated tree even if Windows holds a directory handle."""
    try:
        dest.rename(backup)
    except PermissionError:
        # A reader may prevent a directory rename while allowing file changes.
        # Back up every changed or obsolete file before installing replacements.
        for rel in sorted(existing):
            old = dest / rel
            if rel in incoming and same(source / rel, old):
                continue
            require(old.resolve().is_relative_to(dest.resolve()), f"Unexpected file {old}")
            saved = backup / rel
            saved.parent.mkdir(parents=True, exist_ok=True)
            old.rename(saved)
        for rel in sorted(incoming):
            write_if_changed(source / rel, dest / rel)
        return
    shutil.copytree(source, dest)

def prepare(repo,rev,root,refresh):
    archive = root / "desktop.zip"
    subprocess.run(["git","-C",repo,"archive","--format=zip","-o",archive,rev,"--",*FILES,*DIRS],check=True)
    stage = root / "source"
    with zipfile.ZipFile(archive) as z:
        z.extractall(stage)
    # Run git apply in a standalone tree, never in the developer's index.
    git(stage,"init","--quiet")
    subprocess.run(["git","-C",stage,"apply","--whitespace=nowarn",PORT/"android.patch"],check=True)
    shutil.copyfile(PORT/"mobile.rs",stage/MOBILE)
    if refresh:
        # Resolve the extra Android dependencies against the *new* desktop lock.
        subprocess.run(["cargo","fetch","--target","aarch64-linux-android"],cwd=stage,check=True)
    else:
        shutil.copyfile(PORT/"Cargo.lock",stage/"Cargo.lock")
    version = tomllib.loads((stage/"Cargo.toml").read_text(encoding="utf8"))["workspace"]["package"]["version"]
    model = (stage/"crates/diff-core/src/model.rs").read_text(encoding="utf8")
    codename = re.search(r'TOOL_CODENAME: &str = "([^"]+)"',model)[1]
    require(re.fullmatch(r"[0-9A-Za-z.+-]+",version) and re.fullmatch(r"[\w .-]+",codename),
            "Unexpected version or codename")
    return stage, version, codename

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--desktop",type=Path,help="An existing upstream Git checkout, read-only")
    p.add_argument("--update",action="store_true",help="Refresh the pin and Android lock if upstream code changed")
    p.add_argument("--check",action="store_true",help="Check a materialized engine without overwriting it")
    args=p.parse_args()
    require(not (args.check and args.update),"Use --update and --check separately")
    pin = json.loads(PIN.read_text(encoding="utf8"))
    require(pin["repo"]==REMOTE and re.fullmatch("[0-9a-f]{40}",pin["revision"]),"Invalid upstream pin")
    WORK.mkdir(exist_ok=True)
    if args.desktop:
        repo=args.desktop.resolve()
        rev=git(repo,"rev-parse","HEAD" if args.update else pin["revision"]+"^{commit}")
    else:
        repo,rev=fetch("main" if args.update else pin["revision"])
    tree=source_tree(repo,rev)
    changed = tree != pin["source"]
    if args.update and not changed:
        print("Upstream code unchanged, keeping",pin["revision"])
        return
    require(args.update or not changed,"Unexpected upstream source hashes")
    with tempfile.TemporaryDirectory(dir=WORK) as folder:
        stage,version,codename=prepare(repo,rev,Path(folder),changed)
        candidate = dict(repo=REMOTE,version=version,revision=rev,codename=codename,source=tree)
        if not args.update:
            require(candidate==pin,"Upstream metadata differs from engine/upstream.json")
        if args.check:
            for name in (*FILES,*DIRS):
                loc=stage/name
                targets=[loc] if loc.is_file() else [f for f in loc.rglob("*") if f.is_file()]
                for src in targets:
                    dst=ENGINE/src.relative_to(stage)
                    require(dst.is_file() and same(src,dst),f"Engine drift in {dst}")
        else:
            # Install only after the complete patch and lock resolution have succeeded.
            # Preserve the prior generated source on upgrades. Leave target/ alone.
            for name in DIRS:
                dest=ENGINE/name
                if dest.exists():
                    existing={f.relative_to(dest) for f in dest.rglob("*") if f.is_file()}
                    incoming={f.relative_to(stage/name) for f in (stage/name).rglob("*") if f.is_file()}
                    if existing==incoming and all(same(dest/k,stage/name/k) for k in incoming):
                        continue
                    backup=Path(tempfile.mkdtemp(prefix="previous-engine-",dir=WORK))
                    require(dest.resolve().parent==ENGINE.resolve(),f"Unexpected path {dest}")
                    update_tree(stage/name,dest,backup/name,existing,incoming)
                    continue
                # A scanner may hold handles on the just-extracted Android fixtures
                # on Windows. Copy into the new tree instead of renaming across it.
                shutil.copytree(stage/name,dest)
            for name in FILES:
                write_if_changed(stage/name,ENGINE/name)
            assets=ROOT/"app/src/main/assets/licenses"
            write_if_changed(ENGINE/"LICENSE",assets/"DiffEverything.txt")
            write_if_changed(ENGINE/"THIRD_PARTY_LICENSES.md",assets/"Rust.txt")
            if args.update:
                write_if_changed(stage/"Cargo.lock",PORT/"Cargo.lock")
                PIN.write_text(json.dumps(candidate,indent=2,ensure_ascii=False)+"\n",encoding="utf8",newline="\n")
    print(f"DiffEverything {version} ({codename}) @ {rev[:12]}")

if __name__ == "__main__":
    main()
