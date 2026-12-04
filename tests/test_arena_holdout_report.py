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

    def test_separate_income_aggregate_cannot_be_overwritten_by_map_cells(self):
        def row(i,m,s,label=None):
            return {"challenger":"a","opponent":"b","side":s,
                    "spec":{"map":m,"income":i,"seed":7}, "label":label}
        rows = [row(i,m,s, "win" if i == 1 else "loss")
                for m in ("East","West") for i in (1,2.5) for s in (0,1)]
        report_rows = report(rows,rows)
        self.assertEqual(report_rows[0]["complete_pair_score"], .5)
        group = next(r for r in report_rows if r["map"] is None and r["income"]==1)
        self.assertEqual(group["complete_pair_score"],1.)
        self.assertEqual(group["planned_pairs"],2)

    def test_rejects_win_after_failed_replay(self):
        from arena_holdout_report import verify_rows
        plan = {"challenger":"a","opponent":"b","side":0,"spec":{"map":"m","seed":7}}
        bad = {**plan,"result":{"status":"valid","outcome":"win","winner":0},
               "label":"win","verified_replay":False}
        with self.assertRaises(ValueError):
            verify_rows([bad],[plan])
