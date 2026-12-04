import json
from pathlib import Path
import tempfile
import unittest
from arena_stalemate_probe import read_progress


class ProgressFileTests(unittest.TestCase):
    def test_ignore_only_the_unfinished_tail(self):
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)/"progress.jsonl"
            rows=[{"tick":0,"not_a_verdict":True},{"tick":3600,"not_a_verdict":True}]
            p.write_text("".join(json.dumps(x)+"\n" for x in rows)+'{"tick":7200',encoding="utf-8")
            self.assertEqual(read_progress(p),rows)

    def test_observations_cannot_pose_as_a_verdict(self):
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)/"progress.jsonl"
            p.write_text('{"winner":1,"not_a_verdict":false}\n',encoding="utf-8")
            with self.assertRaises(ValueError):
                read_progress(p)
