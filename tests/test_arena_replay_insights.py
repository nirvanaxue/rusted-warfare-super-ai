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

    def test_cash_trace_distinguishes_queue_capacity_from_liquidity(self):
        states = [
            (2500, 0, 0, 0),
            (2500, 0, 1, 0),
            (2500, 1, 0, 1),
            (2500, 2, 0, 1),
            (1000, 0, 0, 0),
        ]
        def observation(entry):
            credits, ready, unfinished, idle = entry
            return {"strength_credits": 0, "credits": credits,
                    "finished_factories": ready, "unfinished_factories": unfinished,
                    "idle_factories": idle, "free_workers": 1}
        got = side_metrics([{"tick": i * 600, "teams": [observation(s)]}
                            for i, s in enumerate(states)], 0)
        self.assertEqual(got["rich_samples_by_production_state"],
                         {"ready_but_idle": 1, "at_least_one_busy": 1, "only_construction": 1, "none": 1})
