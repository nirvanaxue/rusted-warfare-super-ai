import unittest
from arena_duel import check_engine_contract, classify, pairs, summarize


class Duels(unittest.TestCase):
    def test_pairing_preserves_conditions_and_flips_seats(self):
        plan = list(pairs({"development": ["map"]}, "development", ["A"], ["B"], [1, 2.5],
                          [42], None, 99))
        self.assertEqual(len(plan), 4)
        for a, b in zip(plan[::2], plan[1::2]):
            self.assertEqual([a["side"], b["side"]], [0, 1])
            self.assertEqual(a["spec"]["policies"], list(reversed(b["spec"]["policies"])))
            for k in ("map", "seed", "wall_seconds", "seconds"):
                self.assertEqual(a["spec"][k], b["spec"][k])

    def test_diagnostic_and_hidden_partisan_modifications_are_invalid(self):
        spec = {"seed": 7, "map": "a", "income": 2.5, "seconds": None}
        result = {"status": "valid", "seed": 7, "map": "a", "income": 2.5,
                  "fog": "line-of-sight", "peace_seconds": 0, "termination": "native",
                  "start_credits": [4000, 4000]}
        self.assertTrue(check_engine_contract(spec, result))
        for change in ({"role_fixture": "cohort-contact"}, {"start_credits": [4000, 4001]},
                       {"fog": "off"}, {"income": 2}, {"peace_seconds": 5}):
            self.assertFalse(check_engine_contract(spec, {**result, **change}))

    def test_outcomes_are_not_imputed(self):
        for raw, valid, expected in [
            ({"status": "valid", "outcome": "timeout", "winner": 1}, True, "timeout"),
            ({"status": "valid", "outcome": "win", "winner": 1}, True, "win"),
            ({"status": "valid", "outcome": "win", "winner": 0}, True, "loss"),
            ({"status": "valid", "outcome": "win", "winner": 1}, False, "invalid"),
            ({"status": "error"}, False, "invalid"),
        ]:
            self.assertEqual(classify(raw, 1, valid), expected)

    def test_no_summary_pair_credit_for_a_single_verdict(self):
        plan = list(pairs({"development": ["map"]}, "development", ["A"], ["B"], [1],
                          [42], 120, 99))
        out = summarize([{**plan[0], "label": "win"}, {**plan[1], "label": "timeout"}])[0]
        self.assertEqual(out["matched_blocks_with_two_verdicts"], 0)
        self.assertEqual(out["pair_patterns"], {"unresolved": 1})
        self.assertEqual((out["win"], out["timeout"]), (1, 1))


if __name__ == "__main__":
    unittest.main()
