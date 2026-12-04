import unittest
from pathlib import Path
import tempfile

from play_local import MAP, bundled_maps, difficulty_for, practice_map, process_options


class HumanOpponent(unittest.TestCase):
    def test_champion_default_and_candidate_are_separate(self):
        self.assertEqual(difficulty_for("land-mech-room:6:5:500:900"),90)
        self.assertEqual(difficulty_for("arena-resolved"),91)
        with self.assertRaises(ValueError):
            difficulty_for("arena-cohort-drill")

    def test_process_uses_platform_options(self):
        self.assertIn(next(iter(process_options())), {"creationflags","start_new_session"})

    def test_practice_chooses_only_exact_bundled_maps(self):
        with tempfile.TemporaryDirectory() as tmp:
            assets=Path(tmp)
            (assets/"maps"/"skirmish").mkdir(parents=True)
            (assets/MAP).touch()
            selected="maps/skirmish/[p4]Islands (4p).tmx"
            (assets/selected).touch()
            self.assertEqual(practice_map(assets),MAP)
            self.assertEqual(practice_map(assets,Path(selected).name),selected)
            self.assertEqual(bundled_maps(assets),sorted([selected,MAP]))
            with self.assertRaises(ValueError):
                practice_map(assets,"../custom.tmx")
