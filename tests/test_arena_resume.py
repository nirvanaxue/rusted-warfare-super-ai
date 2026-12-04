import hashlib
from pathlib import Path
import tempfile
import unittest
import arena
from arena_duel import interleave_conditions, pairs, resume_rows


class ResumeTests(unittest.TestCase):
    def test_alternating_arms_uses_same_matches_and_front_loads_pairs(self):
        plan=list(pairs({"holdout":["m","n"]},"holdout",["x","y"],["z"],[1,2.5],[33],None,110))
        order=interleave_conditions(plan)
        self.assertCountEqual(order,plan)
        self.assertEqual([a["challenger"] for a in order[:4]],["x","x","y","y"])
        self.assertEqual([a["side"] for a in order[:4]],[0,1,0,1])
        self.assertTrue(all(a["spec"]["map"]=="m" and "income" not in a["spec"] for a in order[:4]))

    def test_keep_completed_and_archive_only_interrupted(self):
        plan=list(pairs({"development":["m"]},"development",["x"],["z"],[1],[17],None,110))
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp)
            w=root/"match-0000"
            replay=w/"replays"/"match.replay"
            replay.parent.mkdir(parents=True)
            replay.write_bytes(b"replay")
            row={**plan[0],"label":"win","verified_replay":True,
                 "replay_sha256":hashlib.sha256(b"replay").hexdigest(),"result":{"replay":"replays/match.replay"}}
            arena.write(w/"duel-row.json",row)
            arena.write(root/"match-0001"/"match.json",plan[1])
            self.assertEqual(resume_rows(root,plan),{0:row})
            self.assertEqual(len(list((root/"interrupted").glob("*/match-0001/match.json"))),1)
            self.assertEqual(replay.read_bytes(),b"replay")
            replay.write_bytes(b"changed")
            with self.assertRaises(ValueError):
                resume_rows(root,plan)
