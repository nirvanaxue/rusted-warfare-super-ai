import unittest
from arena_checkpoint_report import build


class CheckpointReport(unittest.TestCase):
    def test_no_verdict_and_unrun_slots_stay_distinct(self):
        spec={"map":"m","seed":3}
        plan=[{"opponent":"x","challenger":"a","side":i,"spec":spec} for i in (0,1)]
        first={**plan[0],"label":"invalid","verified_replay":False,"replay_sha256":None,
               "replay_verification_detail":{"state":"no_native_result"},"result":{"status":"invalid"}}
        r=build({"engine":"e","plan":plan,"config_sha256":"s","head":"h"},
                {"engine":"e","completed":[0],"expected":2,"rows":[first]})
        self.assertEqual(r["not_observed"],[1])
        self.assertEqual(r["labels_of_observed_only"],{"invalid":1})
        self.assertFalse(r["coverage"][0]["native_block_complete"])
        first["side"]=1
        with self.assertRaises(ValueError):
            build({"engine":"e","plan":plan,"config_sha256":"s","head":"h"},
                  {"engine":"e","completed":[0],"expected":2,"rows":[first]})
