import unittest
from arena_expansion_report import compare, mine_observations


class ActualExpansion(unittest.TestCase):
    def test_reports_only_sampled_completed_mines(self):
        def row(tick,mines):
            return {"tick":tick,"teams":[{"side":1,"finished_mines":mines,"visible_enemy_buildings":0}]}
        out=mine_observations([row(0,0),row(3600,1),row(7200,2)],1)
        self.assertEqual(out["first_second_mine_sample_tick"],7200)
        self.assertIsNone(out["first_third_mine_sample_tick"])
        self.assertIsNone(out["ready_mines_at_ten_minutes"])

    def test_never_treat_missing_as_no_mines(self):
        self.assertIsNone(compare({"max_finished_mines":3},None))
        self.assertEqual(compare({"max_finished_mines":2},{"max_finished_mines":1}),1)
