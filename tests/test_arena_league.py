import unittest
from arena_league import bounds, next_cell, summarize


def pair(a,b):
    return [{"label":a},{"label":b}]


class LeagueTests(unittest.TestCase):
    def test_no_verdict_keeps_score_interval(self):
        self.assertEqual(bounds(pair("win","invalid")),[.5,1.0])
        self.assertEqual(bounds(pair("draw","timeout")),[.25,.75])
        self.assertEqual(bounds([]),[0,1])

    def test_initial_coverage_then_adaptive_allocation(self):
        cells=[("a","x"),("a","y"),("b","x"),("b","y")]
        played={k:[] for k in cells}
        played[cells[0]]=[pair("loss","loss")]
        self.assertEqual(next_cell(cells,played,3),cells[1])
        self.assertFalse(summarize(cells,played)["a"]["all_cells_sampled"])
        played={k:[pair("win","win")] for k in cells}
        played[cells[1]]=[pair("invalid","win")]
        played[cells[2]]=[pair("loss","loss")]
        self.assertEqual(next_cell(cells,played,3),cells[2])
        played[cells[2]].append(pair("loss","loss"))
        self.assertEqual(next_cell(cells,played,3),cells[1])
        self.assertIsNone(next_cell(cells,played,1))
