import unittest
from arena_select_bridge_maps import select


class BridgeMapSelection(unittest.TestCase):
    def test_detects_independent_topology_without_consulting_outcomes(self):
        def row(name,a,b,score):
            return {"map":name,"score":score,"markers":[{"side":0,"land":a,"flag":True},
                                                        {"side":1,"land":b,"flag":True}]}
        report={"family":"bridge","not_a_match_result":True,
                "maps":[row("wrong",1,2,100),row("a",1,1,-9),row("b",0,1,0),row("c",1,1,200)]}
        self.assertEqual(select(report),["a","b"])

    def test_does_not_accept_ranked_or_partial_census(self):
        with self.assertRaises(ValueError):
            select({"family":"bridge","not_a_match_result":False,"maps":[]})
        self.assertEqual(select({"family":"bridge","not_a_match_result":True,"maps":[{"map":"x","markers":[]}]}),[])
