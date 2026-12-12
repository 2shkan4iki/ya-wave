"""Optional original-binary checks; TINYML_MAPLE must name the pinned executable."""

import json
import os
from pathlib import Path
import tempfile
import unittest

from oracle import ScalarOracle


class ScalarOracleTest(unittest.TestCase):
    def test_rejects_unpinned_executable(self):
        with tempfile.NamedTemporaryFile() as executable:
            executable.write(b"not the pinned Maple binary")
            executable.flush()
            with self.assertRaisesRegex(ValueError, "SHA-256"):
                ScalarOracle(executable.name)

    @unittest.skipUnless(os.environ.get("TINYML_MAPLE"), "Set TINYML_MAPLE to the pinned original executable")
    def test_original_scalar_handlers_match_kotlin_expectations(self):
        oracle = ScalarOracle(os.environ["TINYML_MAPLE"])
        fixture = json.loads(Path(__file__).with_name("scalar-oracle-fixture.json").read_text())
        result = oracle.check(fixture)
        self.assertEqual(53, result["passed"])
        self.assertTrue(all(case["instructions"] < 1000 for case in result["cases"]))
        for opcode, operands in ((44, [1]), (45, []), (1, [1]), (11, [2147483648])):
            with self.assertRaises(ValueError):
                oracle.execute(opcode, operands)


if __name__ == "__main__":
    unittest.main()
