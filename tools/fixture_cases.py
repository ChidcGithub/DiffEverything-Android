"""Android parity and mobile report compatibility corpus."""
from pathlib import Path

engine = Path(__file__).resolve().parents[1] / "engine"

def cases():
    for path in sorted((engine/"fixtures").glob("*/*")):
        if not path.is_file(): continue
        for a,b in [("old","new"),("test1","test2"),("regular","bold"),("manifest1","manifest2")]:
            if a in path.name and (other:=path.with_name(path.name.replace(a,b))).is_file():
                yield [path.relative_to(engine).as_posix(),other.relative_to(engine).as_posix()]
    yield ["fixtures/dir/left","fixtures/dir/right"]
    for mode in ("token","tree","graph"):
        yield ["fixtures/code/old.rs","fixtures/code/new.rs","--mode",mode]
    for flag in ("--sha128","--sha256"):
        yield ["fixtures/binary/old.bin","fixtures/binary/new.bin",flag]
    yield ["fixtures/dir/left","fixtures/dir/right","--max-entries","1"]
    yield ["fixtures/text/old.txt","fixtures/text/old.txt"]
    yield ["fixtures/text/old.txt","fixtures/text/new.txt","--head","1"]
    yield ["fixtures/structured/cross.json","fixtures/structured/cross.yaml"]
    yield ["fixtures/json/old.json","fixtures/json/new.json","--filter","*theme*"]
