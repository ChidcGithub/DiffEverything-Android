"""Compare Android CLI and host CLI on pairs from the upstream corpus. Requires a test emulator."""
import argparse
import json
import os
import subprocess
from pathlib import Path
import shlex
from fixture_cases import cases

root = Path(__file__).resolve().parents[1]
engine = root/"engine"
parser=argparse.ArgumentParser()
parser.add_argument('--serial',default="emulator-5576")
parser.add_argument('--exe',default=str(engine/"target/mobile"/("diff-everything.exe" if os.name=="nt" else "diff-everything")))
parser.add_argument('--abi',default='x86_64',choices=['x86_64','arm64-v8a'])
opts=parser.parse_args()
assert opts.serial.startswith("emulator-")
def adb(*args, **kwargs):
    return subprocess.run(["adb","-s",opts.serial,*args],capture_output=True,timeout=100,**kwargs)
tmp="/data/local/tmp/diff_parity"
adb("shell","mkdir","-p",tmp,check=True)
adb("push",str(root/"app/src/main/jniLibs"/opts.abi/"libdiff.so"),tmp+"/diff",check=True)
adb("shell","chmod","755",tmp+"/diff",check=True)
adb("push",str(engine/"fixtures"),tmp+"/",check=True)

def parse(proc):
    if proc.returncode not in (0,1,3):
        return {"code":proc.returncode,"error":proc.stderr.decode(errors="replace")[:300]}
    data=json.loads(proc.stdout)
    return dict(code=proc.returncode,**{k:data[k] for k in ("status","summary","completeness","verdict","difference_ratio","schema_version","version")},
                kind=data["left"]["kind"],body=data["root"]["body"]["type"],decompiled="decompiled" in data)
results=[]
for case in cases():
    args=case+["--detail","full","--lazy","--format","json","-y","--no-color"]
    pc=subprocess.run([opts.exe,*args],cwd=engine,capture_output=True,timeout=100)
    mobile=adb("shell",f"cd {tmp} && TMPDIR={tmp} ./diff "+shlex.join(args))
    p,m=parse(pc),parse(mobile)
    ok=m==p and "error" not in m
    print("OK" if ok else "CHECK",case,m.get("body"),m["code"],flush=True)
    if not ok:print("Host",p,"Android",m,flush=True)
    results.append(dict(case=case,ok=ok,host=p,android=m))
result_path=root/("work/parity-"+opts.abi+".json")
result_path.parent.mkdir(parents=True,exist_ok=True)
result_path.write_text(json.dumps(results,indent=2),encoding="utf8")
total=sum(row["ok"] for row in results)
print(total,"/",len(results))
if total !=len(results):raise SystemExit(1)
