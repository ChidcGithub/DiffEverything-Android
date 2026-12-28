"""Generate real upstream JSON reports for ReportCompatibilityTest."""
import argparse
from collections import Counter
from pathlib import Path
import subprocess
import json
import os
from fixture_cases import engine, cases

p = argparse.ArgumentParser()
p.add_argument("--exe", type=Path, default=engine/"target/mobile"/("diff-everything.exe" if os.name=="nt" else "diff-everything"))
args = p.parse_args()
folder = engine.parent/"work/fixture-reports"
folder.mkdir(parents=True, exist_ok=True)
types = Counter()
reports = []
for i,case in enumerate(cases()):
    cmd = [str(args.exe.resolve()),*case,"--detail","full","--lazy","--format","json","-y","--no-color"]
    run = subprocess.run(cmd,cwd=engine,capture_output=True,timeout=120)
    if run.returncode not in (0,1,3):
        raise RuntimeError(f"{case} exited with {run.returncode} {run.stderr[:200]!r}")
    data = json.loads(run.stdout)
    kind = data["root"]["body"]["type"]
    types[kind] += 1
    name = f"{i:03d}-{kind}.json"
    (folder/name).write_bytes(run.stdout)
    reports.append(name)
(folder/"index.txt").write_text("\n".join(reports),encoding="utf8")
print(len(reports), types)
