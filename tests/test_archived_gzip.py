import gzip
import hashlib
from pathlib import Path
import tempfile
import unittest
from arena_verify_published import extract_gzip


class ArchivedReplayBytes(unittest.TestCase):
    def test_exact_original_bytes_survive_native_archive(self):
        with tempfile.TemporaryDirectory() as root:
            r=Path(root)
            payload=b"native-replay-sample"*300
            gz=r/"r.replay.gz"; gz.write_bytes(gzip.compress(payload))
            checksum=hashlib.sha256(payload).hexdigest()
            raw=r/"r.replay"
            extract_gzip(gz,raw,checksum)
            self.assertEqual(raw.read_bytes(),payload)
            with self.assertRaises(RuntimeError):
                extract_gzip(gz,r/"wrong.replay","0"*64)
            with self.assertRaises(ValueError):
                extract_gzip(gz,r/"limit.replay",checksum,100)
