import unittest

from arena_factory_story import analyze


class FactoryStoryTest(unittest.TestCase):
    def test_tracks_flat_progress_without_assigned_worker(self):
        vals = [(0, .4, 1, 80), (600, .6, 1, 60), (1200, .6, 0, 210), (1800, 1, 1, 70)]
        trace = [{"tick": tick, "teams": [{"factory_trace": [
            {"id": 3, "type": "landFactory", "progress": progress, "hp_fraction": 1,
             "assigned_workers": workers, "nearest_worker_distance": nearest}
        ]}]} for tick, progress, workers, nearest in vals]
        result, = analyze(trace, 0)
        self.assertEqual(result["id"], 3)
        self.assertEqual(result["completed_at_sample_tick"], 1800)
        self.assertEqual(result["same_progress_intervals"], 1)
        self.assertEqual(result["same_progress_without_any_order_linked_worker"], 1)
        self.assertEqual(result["same_progress_with_nearest_worker_over_150_or_absent"], 1)
