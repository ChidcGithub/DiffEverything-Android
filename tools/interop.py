"""Run instrumented tests, a local Git fixture and the Android -> desktop session round trip."""
from pathlib import Path
import argparse
import json
import os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import threading
import subprocess
import time
import tempfile
import zipfile

root = Path(__file__).resolve().parents[1]
work = root / "work"
work.mkdir(exist_ok=True)
parser = argparse.ArgumentParser()
parser.add_argument("--serial", default="emulator-5576")
parser.add_argument("--desktop", default=str(root/"engine/target/mobile"/("diff-everything.exe" if os.name=="nt" else "diff-everything")))
args = parser.parse_args()
assert args.serial.startswith("emulator-"), "Use an isolated test emulator"
pkg = "io.github.chidc.diffeverything"
def adb(*params,**kwargs):
    return subprocess.run(["adb","-s",args.serial,*map(str,params)],check=True,**kwargs)
def git(folder, *params):
    subprocess.run(["git","-c","user.name=Local Fixture","-c","user.email=fixture@example.test",
        "-c","commit.gpgsign=false","-c","core.autocrlf=false",*params],check=True,cwd=folder)

with tempfile.TemporaryDirectory(dir=work) as folder:
    folder = Path(folder)
    proj = folder / "local"
    repos = folder / "repositories"
    proj.mkdir()
    repos.mkdir()
    git(proj,"init","-q","--initial-branch=main")
    for name,message in (("before","first"),("after","second")):
        (proj/"hello.txt").write_text(message)
        git(proj,"add","hello.txt")
        git(proj,"commit","-q","-m",message + " fixture commit")
        git(proj,"clone","--bare","--no-local","-q",".",str(repos/(name+".git")))
    class GitFixture(BaseHTTPRequestHandler):
        def handle_request(self):
            path,_,query = self.path.partition("?")
            if path not in {"/"+name+".git/"+suffix for name in ("before","after") for suffix in ("info/refs","git-upload-pack")}:
                self.send_error(404)
                return
            length = int(self.headers.get("Content-Length","0"))
            params = dict(os.environ, GIT_PROJECT_ROOT=repos.as_posix(), GIT_HTTP_EXPORT_ALL="1",
                          PATH_INFO=path, QUERY_STRING=query, REQUEST_METHOD=self.command,
                          CONTENT_TYPE=self.headers.get("Content-Type",""), CONTENT_LENGTH=str(length))
            result = subprocess.run(["git","http-backend"],cwd=repos,env=params,
                                    input=self.rfile.read(length),stdout=subprocess.PIPE,check=True)
            headers,body = result.stdout.split(b"\r\n\r\n",1)
            self.send_response(200)
            for line in headers.decode().splitlines():
                k,v = line.split(":",1)
                self.send_header(k,v.strip())
            self.send_header("Content-Length",str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        do_GET = do_POST = handle_request
    daemon = ThreadingHTTPServer(("127.0.0.1",0),GitFixture)
    port = str(daemon.server_address[1])
    threading.Thread(target=daemon.serve_forever,daemon=True).start()
    token = "tcp:"+port
    try:
        adb("reverse",token,token)
        data = adb("shell","am","instrument","-w","-e","gitPort",port,"-e","keepBundle","true",
            pkg+".test/androidx.test.runner.AndroidJUnitRunner",capture_output=True, timeout=260).stdout.decode(errors="replace")
        print(data,flush=True)
        assert "OK (" in data
    finally:
        adb("reverse","--remove",token)
        daemon.shutdown()
        daemon.server_close()
    sample = work/"desktop-test.zip"
    with sample.open("wb") as stream:
        adb("exec-out","run-as",pkg,"cat","cache/desktop-test.zip",stdout=stream)
    extract = folder/"roundtrip"
    with zipfile.ZipFile(sample) as z:
        assert sorted(z.namelist()) == sorted(["A/old.json","B/new.json","session.json","README.txt"])
        z.extractall(extract)
    result = subprocess.run([args.desktop,"--load-session","session.json","--format","json","--no-color"],cwd=extract,capture_output=True)
    assert result.returncode == 1,result.stderr
    doc = json.loads(result.stdout)
    assert doc["status"]=="different" and doc["summary"]["structured_changes"] == 5
    print("OK Android session opened in desktop DiffEverything. Five changes.")
