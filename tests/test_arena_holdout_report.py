import unittest
from arena_holdout_report import report


class PairedReporting(unittest.TestCase):
    def test_unknown_preserves_full_range(self):
        a={"challenger":"a","opponent":"b","spec":{"map":"m","seed":7}}
        plan=[{**a,"side":0},{**a,"side":1}]
        row=report([{**a,"side":0,"label":"win"}],plan)[0]
        self.assertEqual(row["complete_pairs"],0)
        self.assertIsNone(row["complete_pair_score"])
        self.assertEqual(row["all_matches_worst_case"],.5)
        self.assertEqual(row["all_matches_best_case"],1.0)
