import zipfile,hashlib,json
from pathlib import Path
src="rwx/android/build/outputs/apk/release/android-release-unsigned.apk"
with zipfile.ZipFile(src) as original, zipfile.ZipFile("compact.apk","w",compression=zipfile.ZIP_DEFLATED,compresslevel=6,allowZip64=False) as out:
    for item in original.infolist():
        data=original.read(item.filename)
        item.extra=b""
        if item.filename.endswith(".dex"): item.compress_type=zipfile.ZIP_DEFLATED
        out.writestr(item,data)
with zipfile.ZipFile(src) as original, zipfile.ZipFile("compact.apk") as new:
    assert original.namelist()==new.namelist()
    assert all(original.read(p)==new.read(p) for p in original.namelist())
    assets=json.loads(Path("asset-map.json").read_text(encoding='utf8'))
    verified=[p for p,row in assets.items() if p in new.namelist() and hashlib.sha256(new.read(p)).hexdigest()==row['sha256']]
    print("Resource match",len(verified),'/',len(assets),list(set(assets)-set(verified))[:10])
print(Path('compact.apk').stat().st_size)
