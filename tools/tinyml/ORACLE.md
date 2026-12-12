# Scalar instruction oracle

`oracle.py` checks 53 scalar cases against original ARM64 instruction handlers
from Music 8.24 Maple. It requires an extracted, unencrypted executable with
SHA-256 `527a7a16292345aaa7ffb8a452f302dbd033428ec97c2d3700b251531c7f48bd`.
The executable and its instruction bytes are not included in the repository.

```sh
python -m venv /tmp/tinyml-oracle-venv
/tmp/tinyml-oracle-venv/bin/pip install unicorn==2.1.4 capstone==5.0.6
/tmp/tinyml-oracle-venv/bin/python tools/tinyml/oracle.py /path/to/Maple
TINYML_MAPLE=/path/to/Maple /tmp/tinyml-oracle-venv/bin/python -m unittest discover -s tools/tinyml -p test_oracle.py -v
```

`TinyMlNativeOracleTest.kt` runs the same 53 cases through the Kotlin scalar
implementation. Its common test table is generated from a successful original
instruction run, so every committed expectation is checked against the native
result before it is emitted:

```sh
/tmp/tinyml-oracle-venv/bin/python tools/tinyml/oracle.py /path/to/Maple > /tmp/tinyml-oracle-result.json
python tools/tinyml/generate_native_test_fixture.py /tmp/tinyml-oracle-result.json
python tools/tinyml/generate_native_test_fixture.py /tmp/tinyml-oracle-result.json --check
./gradlew :shared:jvmTest --tests com.yawave.app.offline.tinyml.TinyMlNativeOracleTest
```

The generated header records the original executable and instruction hashes and
the two emulator versions. Kotlin compares output bits, controlled exceptions
for native `BRK` cases, and full UInt64 RNG state after RNG/seed operations.

The JSON fixture contains explicit expected words and trap addresses, including
the cases in `TinyMlScalarTest.kt`. Original scalar handlers and their original
decoded-array bounds helper run with synthetic resolved argument arrays. The
only stub is Swift retain at `0x105cfb1d4`, which returns without changing the
object; the oracle stops at `0x102c565c0` before RAM storage. Output includes the
handler addresses, instruction counts, engine versions and hashes of the two
mapped instruction ranges. Each case has a 1,000-instruction and 100-ms limit.

Coverage includes wrapping integer arithmetic, division/remainder traps, exact
Float32 words, conversion boundaries, NaN comparisons, signed shifts and four
SplitMix64 outputs. The initial FPCR is zero. This is instruction emulation with
synthetic operands; it does not establish the native iOS FPCR or decoder, vector,
libm, real downloaded program, model, session, or full application equivalence.
