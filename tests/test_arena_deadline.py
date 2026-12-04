import unittest

from arena_duel import remaining_wall_budget


class AbsoluteDeadline(unittest.TestCase):
    def test_cutoff_bounded_without_changing_native_rules(self):
        spec={"wall_seconds":75,"seconds":None}
        self.assertEqual(remaining_wall_budget(spec,None,0),75)
        self.assertEqual(remaining_wall_budget(spec,150,100),50)
        self.assertEqual(remaining_wall_budget(spec,80,100),0)
        self.assertIsNone(spec["seconds"])
