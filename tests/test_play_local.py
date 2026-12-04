import unittest

from play_local import difficulty_for, process_options


class HumanOpponent(unittest.TestCase):
    def test_champion_default_and_candidate_are_separate(self):
        self.assertEqual(difficulty_for("land-mech-room:6:5:500:900"),90)
        self.assertEqual(difficulty_for("arena-resolved"),91)
        with self.assertRaises(ValueError):
            difficulty_for("arena-cohort-drill")

    def test_process_uses_platform_options(self):
        self.assertIn(next(iter(process_options())), {"creationflags","start_new_session"})
