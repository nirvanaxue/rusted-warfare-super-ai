import unittest

from arena_water_trace import analyze


class CrossingSamples(unittest.TestCase):
    def test_unique_water_sample_is_not_counted_twice(self):
        def frame(tick, x, water):
            u={"id":9,"movement_type":"HOVER","over_water":water,"x":x,"y":0}
            return {"tick":tick,"teams":[{"army_trace":[u]}, {"army_trace":[],"base_x":1200,"base_y":0}]}
        obs=analyze([frame(600,300,True),frame(1200,430,True),frame(1800,800,False)],0)
        self.assertEqual(obs["unique_fighters_sampled_over_water"],1)
        self.assertEqual(obs["water_occupancy_unit_samples_by_movement"],{"HOVER":2})
        self.assertEqual(obs["first_hover_near_enemy_base_sample_tick"],1800)
