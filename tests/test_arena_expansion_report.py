import unittest
from arena_expansion_report import budget_samples, compare, known_mines_at_shared_time, mine_observations, paired_budget_samples


class ActualExpansion(unittest.TestCase):
    def test_reports_only_sampled_completed_mines(self):
        def row(tick,mines):
            return {"tick":tick,"teams":[{"side":1,"finished_mines":mines,"visible_enemy_buildings":0}]}
        out=mine_observations([row(0,0),row(3600,1),row(7200,2)],1)
        self.assertEqual(out["first_second_mine_sample_tick"],7200)
        self.assertIsNone(out["first_third_mine_sample_tick"])
        self.assertIsNone(out["ready_mines_at_ten_minutes"])

    def test_never_treat_missing_as_no_mines(self):
        self.assertIsNone(compare({"max_finished_mines":3},None))
        self.assertEqual(compare({"max_finished_mines":2},{"max_finished_mines":1}),1)


    def test_later_samples_of_the_longer_game_do_not_inflate_the_comparison(self):
        old={0:0,10800:1,14400:1,18000:1}
        new={0:0,10800:1,14400:1,18000:1,21600:3,25200:4}
        self.assertEqual(known_mines_at_shared_time(new,old),(18000,0))
        self.assertEqual(known_mines_at_shared_time(new,{0:0}),(None,None))


    def test_measures_own_finished_armed_only_at_common_preselected_minutes(self):
        def row(tick, land, hover, credits):
            return {"tick":tick,"teams":[
                {"side":0,"armed_by_mobility":{"LAND":99},"credits":15,"visible_enemy_units":0},
                {"side":1,"armed_by_mobility":{"LAND":land,"HOVER":hover},"credits":credits,
                 "visible_enemy_units":4}]}
        old=budget_samples([row(7200,2,0,300),row(10800,3,1,200),row(14400,9,0,20)],1)
        new=budget_samples([row(7200,2,0,500),row(10800,1,1,900),row(18000,90,0,2)],1)
        pair=paired_budget_samples(new,old)
        self.assertEqual([x["game_minute"] for x in pair],[2,3])
        self.assertEqual(pair[-1]["baseline"]["ready_armed"],4)
        self.assertEqual(pair[-1]["candidate"]["ready_armed"],2)
        self.assertEqual(pair[-1]["candidate"]["credits"],900)
        self.assertEqual(paired_budget_samples({},{10800:old[10800]}),[])
