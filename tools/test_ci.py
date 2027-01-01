"""Offline tests for the CI planner. The test suite does not read a signing key."""
import json
import os
import hashlib
import subprocess
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import ci
import check_engine
from check_engine import check_binary
from sync_engine import update_tree
from versioning import bump, choose, code

class EngineTests(unittest.TestCase):
    pin = {"version":"2.0.3", "revision":"0123456789abcdef"*2+"01234567", "codename":"Cyprus"}

    def binary(self, target, machine, revision=None, short=None):
        rev = revision or self.pin["revision"]
        header = b"\x7fELF\x02\x01" + bytes(12) + machine.to_bytes(2, "little")
        # Simulate a commit which exists only as separate instructions in the
        # version formatter. The Android build ID must be sufficient on its own.
        display = b"2.0.3 (Cyprus)\x0001234567\xff89ab"
        stamp = f"\0DiffEverything/Android/v1:{target}:2.0.3:{short or rev[:12]}:{rev}\0"
        return header + display + stamp.encode()

    def test_engine_build_id(self):
        for abi,target,machine in (("arm64-v8a","aarch64-linux-android",183), ("x86_64","x86_64-linux-android",62)):
            with self.subTest(abi=abi):
                binary = self.binary(target,machine)
                check_binary(binary,self.pin,abi)
                bad_inputs = [
                    self.binary(target,machine,revision=self.pin["revision"][:-1]+"0"),
                    self.binary(target,machine,short="abcdef012345"),
                    self.binary(target,0),
                    self.binary("wrong-target",machine),
                    binary.replace(b"2.0.3 (Cyprus)",b"2.0.2 (Cyprus)"),
                    binary.replace(b":2.0.3:",b":2.0.2:"),
                    binary.split(b"\0DiffEverything/Android/")[0]+self.pin["revision"].encode(),
                    binary[:-1],
                ]
                for invalid in bad_inputs:
                    self.assertRaises(SystemExit,check_binary,invalid,self.pin,abi)

    def test_locked_directory_update_keeps_backup(self):
        with tempfile.TemporaryDirectory() as folder:
            source, dest, backup = (Path(folder)/name for name in ("new","old","backup"))
            for root in source,dest:
                root.mkdir()
                (root/"same").write_text("unchanged")
                (root/"edit").write_text(root.name)
            (source/"added").write_text("added")
            (dest/"obsolete").write_text("obsolete")
            rename = Path.rename
            def locked(path, target):
                if path == dest:
                    raise PermissionError("directory open")
                return rename(path,target)
            with patch.object(Path,"rename",locked):
                update_tree(source,dest,backup,{"same","edit","obsolete"},{"same","edit","added"})
            self.assertEqual({p.name:p.read_text() for p in dest.iterdir()},
                             {"same":"unchanged","edit":"new","added":"added"})
            self.assertEqual({p.name:p.read_text() for p in backup.iterdir()},
                             {"edit":"old","obsolete":"obsolete"})

    def test_desktop_audit_respects_git_text_attributes(self):
        with tempfile.TemporaryDirectory() as folder:
            repo = Path(folder)/"desktop"
            generated = Path(folder)/"engine"
            repo.mkdir()
            def git(*args):
                return subprocess.check_output(["git",*args],cwd=repo).decode().strip()
            git("init","-q")
            git("config","core.autocrlf","false")
            (repo/".gitattributes").write_bytes(b"*.bin -text\n")
            for name in (*check_engine.FILES,"fixtures/notes.txt","fixtures/data.bin"):
                for base in (repo,generated):
                    file = base/name
                    file.parent.mkdir(parents=True,exist_ok=True)
                    file.write_bytes(b"original\n")
            git("add",".")
            git("-c","user.name=Test","-c","user.email=fixture@example.test",
                "-c","commit.gpgsign=false","commit","-qm","Fixture")
            pin = {"revision":git("rev-parse","HEAD")}
            mobile = generated/check_engine.MOBILE
            mobile.parent.mkdir(parents=True)
            mobile.touch()
            with patch.object(check_engine,"ENGINE",generated):
                (generated/"LICENSE").write_bytes(b"original\r\n")
                (generated/"fixtures/notes.txt").write_bytes(b"original\r\n")
                check_engine.check_desktop(repo,pin)
                (generated/"fixtures/data.bin").write_bytes(b"original\r\n")
                with self.assertRaisesRegex(SystemExit,"data.bin"):
                    check_engine.check_desktop(repo,pin)
                (generated/"fixtures/data.bin").write_bytes(b"original\n")
                (generated/"LICENSE").write_bytes(b"changed\n")
                with self.assertRaisesRegex(SystemExit,"LICENSE"):
                    check_engine.check_desktop(repo,pin)

class VersionTests(unittest.TestCase):
    def test_release_copy_uses_tagged_engine(self):
        pin=EngineTests.pin
        title,body=ci.release_text("1.0.4",pin)
        self.assertIn("Android 1.0.4",title)
        self.assertIn("Engine 2.0.3",title)
        self.assertIn("/commit/"+pin["revision"],body)
        self.assertIn("/blob/v1.0.4/signer-sha256.txt",body)
        self.assertNotRegex(title+body, r"[\u4e00-\u9fff]")
        for abi in ("arm64-v8a","x86_64","universal"):
            self.assertIn(abi,body)

    def test_existing_installs(self):
        self.assertEqual([code(f"1.0.{n}") for n in range(4)],[1,2,3,4])
        self.assertLess(code("1.9.999"),code("1.10.0"))
        self.assertLess(code("1.999.999"),code("2.0.0"))

    def test_auto_patch(self):
        self.assertEqual(choose("1.0.2"),"1.0.3")
        self.assertEqual(bump("1.2.999"),"1.3.0")
        self.assertEqual(bump("1.999.999"),"2.0.0")
        self.assertRaises(ValueError,bump,"2100.999.999")

    def test_validate_tag(self):
        self.assertEqual(choose("1.0.2","v1.0.2"),"1.0.2")
        self.assertEqual(choose("1.0.2","v2.4.0"),"2.4.0")
        for tag in ("bad","v1.0","v1.0.0","v0.1.0","v1.0.4-test","v1.0.012","v1.0.1000","v1.2.3\nINJECT=1"):
            self.assertRaises(ValueError,choose,"1.0.2",tag)

    def test_engine_only(self):
        source=ci.pin()["source"]
        tree={"tree":[{"path":k,"sha":v} for k,v in source.items()]+[{"path":"docs","sha":"new"}]}
        self.assertFalse(ci.changed(tree,source))
        tree["tree"][0]["sha"]="changed"
        self.assertTrue(ci.changed(tree,source))
        self.assertRaises(ValueError,ci.changed,dict(tree,truncated=True),source)
        self.assertRaises(ValueError,ci.changed,{"tree":[]},source)

    def test_plan_skip_or_release(self):
        source=ci.pin()["source"]
        tree={"tree":[{"path":k,"sha":v} for k,v in source.items()]}
        with tempfile.TemporaryDirectory() as tmp, patch.object(os,"environ",dict(os.environ,GITHUB_REF="refs/heads/main",RELEASE_MODE="sync",GITHUB_OUTPUT="")), \
                patch.object(ci,"VERSION_FILE",Path(tmp)/"version.txt"), patch.object(ci,"read",return_value=json.dumps(tree)), \
                patch.object(ci,"output") as output, patch.object(ci,"releases",return_value=[]), patch.object(ci,"run") as run:
            ci.plan()
            output.assert_called_once_with("build","false")
            run.assert_not_called()
            tree["tree"][0]["sha"]="a"*40
            with patch.object(ci,"read",return_value=json.dumps(tree)), \
                    patch.object(ci,"pin",side_effect=[{"source":source},{"source":source}]+[{"source":{},"revision":"new","version":"2.0.3"}]*3):
                ci.plan()
            run.assert_called_once()
            output.assert_any_call("build","true")
            output.assert_any_call("tag","v"+bump(ci.current()))
            self.assertEqual(ci.VERSION_FILE.read_text().strip(),bump(ci.current()))

class PublicationTests(unittest.TestCase):
    """Use real local Git branches and tags. No GitHub write operations."""
    def setUp(self):
        temp = tempfile.TemporaryDirectory(ignore_cleanup_errors=True)
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name) / "clone"
        self.root.mkdir()
        self.bare = self.root.parent / "remote.git"
        self.state = self.root / "engine/upstream.json"
        self.version = self.root / "version.txt"
        self.dist = self.root / "dist"
        self.dist.mkdir()
        (self.root / "engine/port").mkdir(parents=True)
        self.state.write_bytes(ci.PIN.read_bytes())
        (self.root / "engine/port/Cargo.lock").write_text("fixture\n")
        self.version.write_text("1.0.2\n")
        (self.root/"signer-sha256.txt").write_text("fixture-cert\n")
        self.git("init","-q","-b","main")
        self.git("config","user.name","Test")
        self.git("config","user.email","fixture@example.test")
        self.git("config","commit.gpgsign","false")
        self.git("config","tag.gpgsign","false")
        self.git("config","core.autocrlf","false")
        self.git("add","--",*ci.STATE)
        self.git("commit","-qm","Fixture")
        self.git("init","-q","--bare",str(self.bare))
        self.git("remote","add","origin",str(self.bare))
        self.git("push","-qu","origin","main")
        self.git("switch","-q","--detach")
        self.actions=[]
        self.draft=False
        self.incomplete=False
        read,run=ci.read,ci.run
        def local_run(*args,**kwargs):
            if args[0]=="git":
                return run(*args,**kwargs)
            self.assertEqual(("gh","release"),args[:2])
            self.actions.append(args[2])
        def local_read(*args):
            if args[0]=="git":
                return read(*args)
            self.assertEqual(("gh","release","view"),args[:3])
            return json.dumps({"assets":[] if self.incomplete else [
                {"name":p.name,"size":p.stat().st_size,"digest":"sha256:"+hashlib.sha256(p.read_bytes()).hexdigest()}
                for p in self.dist.iterdir() if p.suffix in (".apk",".txt")]})
        for name,value in dict(ROOT=self.root,PIN=self.state,VERSION_FILE=self.version,
                               current=lambda:self.version.read_text().strip(),
                               run=local_run,read=local_read,
                               releases=lambda:[{"tagName":"v1.0.3","isDraft":True}] if self.draft else []).items():
            item=patch.object(ci,name,value)
            item.start()
            self.addCleanup(item.stop)
        self.version.write_text("1.0.3\n")
        (self.dist/"certificate-sha256.txt").write_text("fixture-cert\n")
        lines=[]
        for abi in ("arm64-v8a","x86_64","universal"):
            f=self.dist/f"DiffEverything-1.0.3-{abi}.apk"
            f.write_bytes(abi.encode())
            lines.append(hashlib.sha256(f.read_bytes()).hexdigest()+"  "+f.name)
        (self.dist/"SHA256SUMS.txt").write_text("\n".join(lines)+"\n")

    def git(self,*args):
        return subprocess.check_output(["git",*args],cwd=self.root).decode().strip()

    def publish(self,mode):
        with patch.object(os,"environ",dict(os.environ,RELEASE_MODE=mode,RELEASE_TAG="v1.0.3")):
            ci.publish()

    def test_auto_sync_commits_pin_version_and_tag_together(self):
        data=ci.pin()
        data["revision"]="1"*40
        self.state.write_text(json.dumps(data)+"\n")
        self.publish("sync")
        self.assertEqual(self.git("rev-parse","origin/main"),self.git("rev-parse","v1.0.3"))
        self.assertEqual(self.git("show","v1.0.3:version.txt"),"1.0.3")
        self.assertEqual(json.loads(self.git("show","v1.0.3:engine/upstream.json")),data)
        self.assertEqual(self.actions,["create","upload","edit"])

    def test_tag_does_not_move_and_draft_can_resume(self):
        self.git("tag","v1.0.3","HEAD")
        self.git("push","-q","origin","refs/tags/v1.0.3")
        original=self.git("rev-parse","v1.0.3")
        self.incomplete=True
        self.assertRaises(SystemExit,self.publish,"tag")
        self.assertEqual(self.actions,["create","upload"])
        self.git("switch","--detach",original)
        self.version.write_text("1.0.3\n")
        self.draft=True
        self.incomplete=False
        self.publish("tag")
        self.assertEqual(self.git("rev-parse","v1.0.3"),original)
        self.assertEqual(self.git("show","origin/main:version.txt"),"1.0.3")
        self.assertEqual(self.actions,["create","upload","upload","edit"])

    def test_corrupt_assets_never_publish(self):
        (self.dist/"DiffEverything-1.0.3-universal.apk").write_bytes(b"bad")
        self.assertRaises(SystemExit,self.publish,"bump")
        self.assertEqual(self.actions,[])
        self.assertEqual(self.git("show","origin/main:version.txt"),"1.0.2")

if __name__=="__main__":
    unittest.main()
