"""Private semantic configuration must never overwrite user files or reuse a fixed secret."""
import importlib.util
import stat
import tempfile
import unittest
from pathlib import Path

spec=importlib.util.spec_from_file_location('enable_semantic',Path(__file__).resolve().parents[1]/'enable_semantic.py')
setup=importlib.util.module_from_spec(spec);spec.loader.exec_module(setup)
class SemanticSetupTests(unittest.TestCase):
 def test_generated_tokens_are_private_and_distinct(self):
  with tempfile.TemporaryDirectory() as directory:
   a=Path(directory)/'a';b=Path(directory)/'b';self.assertTrue(setup.create(a));self.assertTrue(setup.create(b));self.assertEqual(stat.S_IMODE(a.stat().st_mode),0o600)
   left=dict(line.split('=',1) for line in a.read_text().splitlines());right=dict(line.split('=',1) for line in b.read_text().splitlines())
   self.assertGreaterEqual(len(left['SEMANTIC_EMBEDDING_API_KEY']),32);self.assertNotEqual(left['SEMANTIC_EMBEDDING_API_KEY'],right['SEMANTIC_EMBEDDING_API_KEY'])
 def test_existing_file_and_symlink_target_are_never_overwritten(self):
  with tempfile.TemporaryDirectory() as directory:
   existing=Path(directory)/'existing';existing.write_text('user configuration');link=Path(directory)/'link';link.symlink_to(existing)
   self.assertFalse(setup.create(existing));self.assertFalse(setup.create(link));self.assertEqual(existing.read_text(),'user configuration')
if __name__=='__main__':unittest.main()
