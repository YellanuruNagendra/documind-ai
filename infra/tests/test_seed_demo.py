import importlib.util
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location("seed_demo", Path(__file__).resolve().parents[1] / "seed_demo.py")
seed_demo = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(seed_demo)


class SeedDemoTests(unittest.TestCase):
    def test_multipart_upload_body(self):
        body, content_type = seed_demo.build_multipart("Getting Started.txt", b"hello demo", boundary="Boundary42")
        self.assertIn("multipart/form-data; boundary=Boundary42", content_type)
        self.assertIn(b'name="file"; filename="Getting Started.txt"', body)
        self.assertIn(b"hello demo", body)
        self.assertTrue(body.endswith(b"--Boundary42--\r\n"))

    def test_sample_content_answers_seeded_questions(self):
        self.assertIn("forty-two cups of tea", seed_demo.SAMPLE_TEXT)
        self.assertIn("Bengaluru", seed_demo.SAMPLE_TEXT)
        self.assertGreaterEqual(len(seed_demo.QUESTIONS), 2)
        self.assertEqual(seed_demo.DEMO_COLLECTION_NAME, "Demo Workspace")


if __name__ == "__main__":
    unittest.main()
