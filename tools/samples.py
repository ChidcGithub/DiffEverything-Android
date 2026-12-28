"""Build small, inert Android fixtures for snapshot and upgrade tests. No device is modified."""
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SDK = Path(os.environ.get("ANDROID_HOME", ROOT / "work/sdk"))
TOOLS = SDK / "build-tools/37.0.0"
ANDROID = SDK / "platforms/android-37.2/android.jar"
OUT = ROOT / "work/samples"
WIN = sys.platform == "win32"

def tool(name, batch=False):
    return TOOLS / (name + ((".bat" if batch else ".exe") if WIN else ""))

def run(*args):
    subprocess.run([str(a) for a in args], check=True)

def fixture(name, package, title, version, permission, component=""):
    d = OUT / name
    d.mkdir(parents=True, exist_ok=True)
    manifest = d / "AndroidManifest.xml"
    manifest.write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="io.diffeverything.fixture.{package}" android:versionCode="{version}" android:versionName="{version}.0">
    <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="36" />
    <uses-permission android:name="android.permission.{permission}" />
    <application android:label="{title}" android:hasCode="false" android:allowBackup="false" android:icon="@mipmap/fixture">
        {component}
    </application>
</manifest>""", encoding="utf-8")
    assets = d / "assets"
    assets.mkdir(exist_ok=True)
    (assets / "release.txt").write_text(f"name={title}\nversion={version}.0\n", encoding="utf-8")
    symbol,bg = {"notes":("edit_note_fill","#0079B9"),"clock":("history_fill","#CC5530"),
                 "gallery":("image","#008579")}[package]
    res = d / "res"
    for sub in ("drawable","mipmap-anydpi-v26","values"):
        (res / sub).mkdir(exist_ok=True,parents=True)
    icon = (ROOT / f"app/src/main/res/drawable/ic_{symbol}.xml").read_text(encoding="utf-8")
    (res/"drawable/mark.xml").write_text(icon.replace("#FF000000","#FFFFFFFF"),encoding="utf-8")
    (res/"drawable/mark_fg.xml").write_text('<inset xmlns:android="http://schemas.android.com/apk/res/android" android:drawable="@drawable/mark" android:inset="27%"/>')
    (res/"values/colors.xml").write_text(f'<resources><color name="background">{bg}</color></resources>')
    (res/"mipmap-anydpi-v26/fixture.xml").write_text('<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android"><background android:drawable="@color/background"/><foreground android:drawable="@drawable/mark_fg"/></adaptive-icon>')
    archive = d / "res.zip"
    run(tool("aapt2"),"compile","--dir",res,"-o",archive)
    raw = d / "unsigned.apk"
    aligned = d / "aligned.apk"
    run(tool("aapt2"), "link", "-I", ANDROID, "--manifest", manifest, "-A", assets, "-o", raw,archive)
    run(tool("zipalign"), "-f", "4", raw, aligned)
    run(tool("apksigner", True), "sign", "--ks", OUT / "fixture.jks", "--ks-pass", "pass:fixture", "--out", OUT / (name + ".apk"), aligned)

if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    if not (OUT / "fixture.jks").exists():
        run("keytool", "-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048",
            "-keystore", OUT / "fixture.jks", "-storepass", "fixture", "-dname", "CN=Local UI test", "-validity", "3650")
    fixture("notes-v1", "notes", "松果笔记", 1, "VIBRATE")
    fixture("notes-v2", "notes", "松果笔记", 2, "CAMERA", '<service android:name=".Sync" android:exported="false" android:enabled="false" />')
    fixture("clock", "clock", "时光钟", 1, "VIBRATE")
    fixture("gallery", "gallery", "云朵相册", 1, "READ_MEDIA_IMAGES")
