"""Release versions are the only source of Android versionCode values."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
VERSION_FILE = ROOT/"version.txt"
PART = r"(?:0|[1-9][0-9]{0,2})"
VALID = re.compile(rf"[1-9][0-9]{{0,3}}\.{PART}\.{PART}")

def numbers(version):
    if not VALID.fullmatch(version):
        raise ValueError("Expected a stable Android version M.m.p (e.g. 1.0.3)")
    values = tuple(map(int,version.split(".")))
    if values[0]>2100:
        raise ValueError("Android versionCode out of range")
    return values

def code(version):
    major,minor,patch = numbers(version)
    return (major-1)*1_000_000 + minor*1_000 + patch+1

def bump(version):
    major,minor,patch = numbers(version)
    if patch==999:
        major,minor,patch=major+(minor==999),(minor+1)%1000,0
    else:
        patch+=1
    result=f"{major}.{minor}.{patch}"
    numbers(result)
    return result

def current():
    version = VERSION_FILE.read_text(encoding="utf8").strip()
    numbers(version)
    return version

def choose(base,tag=None):
    if tag is None:
        return bump(base)
    if not tag.startswith("v"):
        raise ValueError("Use a vM.m.p release tag")
    target=tag[1:]
    if code(target)<code(base):
        raise ValueError(f"Refusing to downgrade {base} to {target}")
    return target
