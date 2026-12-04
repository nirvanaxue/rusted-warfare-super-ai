import unittest
from arena_ablation import contrast

class PairedAblation(unittest.TestCase):
    def test_unequal_or_invalid_side_is_not_imputed(self):
        base={"spec":{"map":"a","seed":7,"income":2.5},"opponent":"old"}
        rows=[{**base,"side":0,"challenger":"a","label":"win"},
              {**base,"side":1,"challenger":"a","label":"invalid"},
              {**base,"side":0,"challenger":"b","label":"loss"},
              {**base,"side":1,"challenger":"b","label":"win"}]
        test=contrast(rows,"a","b","old")
        self.assertEqual(test["paired_seat_transitions"],{"win->loss":1,"invalid->win":1})
        self.assertIsNone(test["paired_blocks"][0]["mean_delta"])
