"""Offline tests for the CI planner. The test suite does not read a signing key."""
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import ci
from versioning import bump, choose, code

class VersionTests(unittest.TestCase):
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
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ,{"GITHUB_REF":"refs/heads/main","RELEASE_MODE":"sync","GITHUB_OUTPUT":""}), \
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

if __name__=="__main__":
    unittest.main()
