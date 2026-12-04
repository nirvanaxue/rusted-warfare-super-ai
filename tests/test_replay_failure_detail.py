from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from arena_duel import verification_detail


class FailureDetail(unittest.TestCase):
    def test_checksum_divergence_is_not_wall_timeout(self):
        with TemporaryDirectory() as d:
            root=Path(d)
            (root/"replay-check.log").write_text(
                "RW: Replay checksum: checksums don't match!!\n"
                "RW: Replay checksum: game frameNumber:178650\nRWAI_REPLAY_OK\n")
            self.assertEqual(verification_detail(root,{"status":"valid"},False),
                {"state":"checksum_divergence","first_mismatch_tick":178650})
            self.assertEqual(verification_detail(root,{"status":"error","reason":"wall-clock deadline exceeded"},False),
                {"state":"no_native_result","reason":"wall-clock deadline exceeded"})
