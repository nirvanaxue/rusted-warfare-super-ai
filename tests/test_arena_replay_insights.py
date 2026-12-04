import unittest
from arena_replay_insights import side_metrics


class InsightTest(unittest.TestCase):
    def test_mine_first_counts_completed_not_blueprint(self):
        ticks = [0, 600, 1200]
        teams = [{"strength_credits": tick, "resource_sites": [{"build_progress": progress}]}
                 for tick, progress in zip(ticks, (0, .6, 1))]
        got = side_metrics([{"tick": i, "teams": [s]} for i, s in zip(ticks, teams)], 0)
        self.assertEqual(got["first_completed_mine_sample_tick"], 1200)
        self.assertEqual(got["peak_completed_mines_sampled"], 1)
        self.assertEqual(got["peak_fighting_unit_value_sampled"], 1200)
