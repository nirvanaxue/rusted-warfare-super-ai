"""Audit pinned RWX source against the explicit desktop overlay, not the game's outcome."""
import hashlib
import json
from pathlib import Path

ROOT=Path(__file__).resolve().parent
CATALOG="core/src/main/java/com/corrodinggames/rts/game/ai/custom/CustomAiCatalog.java"
ADDED=(
    b"                com.corrodinggames.rts.game.ai.custom.training.TrainingStrategy.definition(),\n",
    b"                com.corrodinggames.rts.game.ai.custom.training.ArenaAllocator.definition(),\n",
)


def blob(data):
    return hashlib.sha1(f"blob {len(data)}\0".encode()+data).hexdigest()


def audit():
    lock=json.loads((ROOT/"environment.json").read_text())
    base=ROOT/'.local/upstream'/lock['rwx']['folder']
    pinned={}
    for line in (ROOT/'upstream-files.tsv').read_text().splitlines():
        sha,path=line.split('\t',1)
        pinned[path]=sha
    scope={p:sha for p,sha in pinned.items()
           if p.endswith(('.java','.kt','.kts','.tmx','.ini','.py','.properties'))}
    overlay={str(p.relative_to(ROOT/'overlay')):p
             for p in (ROOT/'overlay').rglob('*') if p.is_file()}
    errors=[]
    for p,sha in scope.items():
        f=base/p
        if not f.is_file(): errors.append((p,'missing')); continue
        raw=f.read_bytes()
        if p in overlay: continue
        if p==CATALOG:
            for row in ADDED:
                if raw.count(row)!=1: errors.append((p,'unexpected registration count'))
                raw=raw.replace(row,b'',1)
        if blob(raw)!=sha: errors.append((p,'unexpected source blob'))
    for p,source in overlay.items():
        f=base/p
        if not f.is_file() or f.read_bytes()!=source.read_bytes():
            errors.append((p,'overlay not installed verbatim'))
    return {"pinned_revision":lock['rwx']['revision'], "scoped_pinned_files":len(scope),
            "explicit_overlay_files":len(overlay),"unexpected":errors}


if __name__=="__main__":
    report=audit()
    print(json.dumps(report,ensure_ascii=False,indent=2))
    raise SystemExit(int(bool(report["unexpected"])))
