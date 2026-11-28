"""Verify a small fixed Linux skirmish set without a game-time limit."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import arena

SET = [
 ("style-air-v4","maps/skirmish/[p4]Island freeze (4p) [by hxyy].tmx",43391,"air-raid"),
 ("style-mech-v3","maps/skirmish/[p4]Desert (4p).tmx",43371,"land-mech-room:6:5:500:900"),
 ("style-tank-v4","maps/skirmish/[p2]Two_cold_sides (2p).tmx",43381,"ground-rush"),
]

def main():
 p=argparse.ArgumentParser(description=__doc__)
 p.add_argument("--run",default="three-styles-check")
 p.add_argument("--workers",default=2,choices=(1,2,3),type=int)
 a=p.parse_args()
 if not a.run or not all(c.isascii() and (c.isalnum() or c in "_-") for c in a.run):
  p.error("Use an ASCII run name")
 root=arena.RUNS/a.run
 jobs=[(side,*x) for x in SET for side in (0,1)]
 with arena.coordinator_lock(root):
  plan=root/"plan.json"
  if plan.exists():p.error("Use a new run name for clean replays")
  arena.write(plan,{"fingerprint":arena.engine_fingerprint(),"jobs":jobs})
  def play(entry):
   i,(side,policy,mp,seed,enemy)=entry
   left,right=(policy,enemy) if side==0 else (enemy,policy)
   folder=arena.job(root,i)
   r=arena.run_match(arena.spec(mp,left,right,seed,None,income=2.5),folder)
   assert r.get('termination')=='native' and r['status']=='valid' and arena.verify_replay(folder,r),i
   result={"game":i,"map":mp,"seed":seed,"seat":side,"policy":policy,"opponent":enemy,"verdict":
     "draw" if r["outcome"]=="draw" else "win" if r["winner"]==side else "loss",
     "ticks":r["ticks"],"replay_verified":True}
   print(result,flush=True)
   return result
  with ThreadPoolExecutor(max_workers=a.workers) as pool: results=list(pool.map(play,enumerate(jobs)))
  arena.write(root/"report.json",{"games":results})

if __name__=="__main__":main()
