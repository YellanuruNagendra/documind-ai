import importlib.util
import os
from pathlib import Path
import tempfile
import unittest

path=Path(__file__).resolve().parents[1]/'init_env.py'
spec=importlib.util.spec_from_file_location('init_env',path);module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)

class InitEnvTests(unittest.TestCase):
    def test_generated_configuration_is_private_random_and_matches_ports(self):
        with tempfile.TemporaryDirectory() as directory:
            output=Path(directory)/'.env';module.create_env(output,55433,58081,5174)
            values=dict(line.split('=',1) for line in output.read_text().splitlines() if '=' in line and not line.startswith('#'))
            self.assertEqual(0o600,output.stat().st_mode&0o777)
            self.assertEqual(64,len(values['JWT_SECRET']));self.assertEqual(64,len(values['DATABASE_PASSWORD']))
            self.assertNotEqual(values['JWT_SECRET'],values['DATABASE_PASSWORD']);self.assertIn(':55433/',values['DATABASE_URL']);self.assertEqual('http://localhost:58081',values['VITE_API_PROXY_TARGET'])
            self.assertEqual('',values['OPENROUTER_API_KEY']);self.assertEqual('false',values['DOCUMIND_EVALUATION_ENABLED'])
    def test_existing_configuration_is_never_overwritten(self):
        with tempfile.TemporaryDirectory() as directory:
            output=Path(directory)/'.env';output.write_text('existing user work')
            with self.assertRaises(FileExistsError):module.create_env(output)
            self.assertEqual('existing user work',output.read_text())
    def test_invalid_or_overlapping_ports_rejected_without_creating_file(self):
        with tempfile.TemporaryDirectory() as directory:
            output=Path(directory)/'.env'
            for ports in [(5432,5432,5173),(0,8080,5173),(5432,70000,5173)]:
                with self.assertRaises(ValueError):module.create_env(output,*ports)
            self.assertFalse(output.exists())

if __name__=='__main__':unittest.main()
