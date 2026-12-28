"""Convert only the Material Symbols Rounded used by the app to native drawables."""
from pathlib import Path
import base64,re,tarfile, hashlib, xml.etree.ElementTree as ET, urllib.request
root=Path(__file__).resolve().parents[1]
archive=root/"work/icons600.tgz"
if not archive.exists():
    archive.parent.mkdir(parents=True,exist_ok=True)
    urllib.request.urlretrieve("https://registry.npmjs.org/@material-symbols/svg-600/-/svg-600-0.51.0.tgz",archive)
assert base64.b64encode(hashlib.sha512(archive.read_bytes()).digest()).decode() == "e8xq+YQjDT7Qy8cT+11UyJRJ8AaWPY76zoHMz5vKr5wZk8U6TZFlVxK6ek29Xc2i6UR/3aTTBUkXeArz31m2+g=="
icons=set()
for path in (root/"app/src/main").rglob("*"):
    if path.suffix in {".kt",".xml"}:
        icons.update(re.findall(r"(?:R[.]drawable[.]|@drawable/)ic_([a-z0-9_]+)",path.read_text(encoding="utf8")))
icons=sorted(name[:-5]+"-fill" if name.endswith("_fill") else name for name in icons)
res=root/"app/src/main/res/drawable"
res.mkdir(parents=True,exist_ok=True)
with tarfile.open(archive) as t:
    (root/"app/src/main/assets/licenses/MaterialSymbols.txt").write_bytes(t.extractfile("package/LICENSE").read())
    for name in icons:
        try:svg=ET.fromstring(t.extractfile(f"package/rounded/{name}.svg").read())
        except KeyError as e:
            raise RuntimeError(f"Material Symbol not found: {name}") from e
        x,y,w,h=svg.attrib["viewBox"].split()
        lines=[f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="{w}" android:viewportHeight="{h}">', f'    <group android:translateY="{-int(y)}">']
        for path in svg:
            if "d" in path.attrib:
                lines.append(f'        <path android:fillColor="#FF000000" android:pathData="{path.attrib["d"]}"/>')
        lines.extend(["    </group>","</vector>"])
        xml="\n".join(lines)+"\n"
        (res/("ic_"+name.replace("-","_")+".xml")).write_text(xml,encoding="utf8")
        if name in {"apps", "layers-fill", "edit_note-fill"}:
            short = name.removesuffix("-fill")
            (res/("shortcut_"+short+".xml")).write_text(xml.replace("#FF000000", "#FF00669D"),encoding="utf8")
# Only remove obsolete symbols that match this converter's vector format.
keep = {"ic_"+i.replace("-","_") for i in icons}
for path in res.glob("ic_*.xml"):
    if path.stem not in keep:
        text = path.read_text(encoding="utf8")
        if 'android:viewportWidth="960"' in text and '<group android:translateY="960">' in text and '#FF000000' in text:
            path.unlink()
print(f"{len(icons)} Material Symbols Rounded, weight 600")
