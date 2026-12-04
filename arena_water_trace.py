"""Summarize native replay evidence of water crossing, not the recipe's intent."""
from collections import Counter
from pathlib import Path
import argparse
import json

def analyze(trace,side):
    seen={}
    on_water=Counter()
    water_ids=set()
    front_ticks=[]
    for f in trace:
        t=f["tick"]
        own=f["teams"][side]
        foe=f["teams"][1-side]
        for u in own["army_trace"]:
            if "movement_type" not in u or "over_water" not in u:
                raise ValueError("Regenerate the trace with the water-sampling overlay")
            k=u["movement_type"]
            seen[u["id"]]=k
            if u["over_water"]:
                on_water[k]+=1
                water_ids.add(u["id"])
            if k=="HOVER" and "base_x" in foe:
                d=(u["x"]-foe["base_x"])**2+(u["y"]-foe["base_y"])**2
                if d <= 450**2: front_ticks.append(t)
    return {"sampled_unit_ids_by_movement":Counter(seen.values()),
            "water_occupancy_unit_samples_by_movement":on_water,
            "unique_fighters_sampled_over_water":len(water_ids),
            "first_hover_near_enemy_base_sample_tick":min(front_ticks) if front_ticks else None}

if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("trace",type=Path)
    p.add_argument("--side",type=int,choices=(0,1),required=True)
    a=p.parse_args()
    print(json.dumps(analyze(json.loads(a.trace.read_text()),a.side),ensure_ascii=False,indent=2))
