#!/usr/bin/env python3
"""Bounded ARM64 oracle for pure scalar handlers in the pinned Music 8.24 build.

Install optional dependencies outside the project:
  python -m venv /tmp/tinyml-oracle-venv
  /tmp/tinyml-oracle-venv/bin/pip install unicorn==2.1.4 capstone==5.0.6
Run:
  /tmp/tinyml-oracle-venv/bin/python tools/tinyml/oracle.py /path/to/Maple

The app, decoder and model are never launched. Original handler instructions and
the original decoded-array bounds helper run with synthetic arrays. Swift retain
is replaced by an identity return; execution stops before the original RAM store.
Libm, vector helpers, recommendation behavior and native iOS FPCR are not covered.
"""

import argparse
import hashlib
import json
from pathlib import Path
import struct

from extract_dispatch import EXPECTED_SHA256, read_at, segments, sha256

HANDLERS = {
    1: 0x102C58514, 2: 0x102C5839C, 3: 0x102C581BC, 4: 0x102C58424,
    5: 0x102C57FD4, 6: 0x102C58778, 7: 0x102C5810C, 8: 0x102C58170,
    9: 0x102C58874, 10: 0x102C57DC8, 11: 0x102C57F0C, 12: 0x102C586D8,
    13: 0x102C58994, 14: 0x102C58728, 15: 0x102C57CC4, 16: 0x102C58944,
    17: 0x102C57C74, 18: 0x102C58688, 19: 0x102C57D48, 20: 0x102C58820,
    21: 0x102C57F84, 22: 0x102C57F44, 23: 0x102C587C4, 24: 0x102C58B0C,
    25: 0x102C57D14, 44: 0x102C58DB0, 45: 0x102C58AE8,
}
CODE_RANGES = ((0x102C56000, 0x6000), (0x102C2B000, 0x2000))
SWIFT_RETAIN = 0x105CFB1D4
RAM_STORE = 0x102C565C0
SEED_FINISH = 0x102C5A5F8
ARENA = 0x20000000
SELF = ARENA
FRAME = ARENA + 0x1000
RESOLVED = ARENA + 0x2000
RAW = ARENA + 0x3000
RAM_OBJECT = ARENA + 0x4000
MASK64 = (1 << 64) - 1


def signed_word(value):
    return struct.unpack("<i", struct.pack("<I", value & 0xFFFFFFFF))[0]


class ScalarOracle:
    def __init__(self, executable):
        try:
            import capstone
            import unicorn
            from unicorn import arm64_const
        except ImportError as error:
            raise RuntimeError("Install unicorn==2.1.4 and capstone==5.0.6 in an isolated venv") from error
        self.unicorn, self.registers = unicorn, arm64_const
        self.decoder = capstone.Cs(capstone.CS_ARCH_ARM64, capstone.CS_MODE_ARM)
        self.versions = {"unicorn": unicorn.__version__, "capstone": capstone.__version__}
        with Path(executable).open("rb") as stream:
            digest = sha256(stream)
            if digest != EXPECTED_SHA256:
                raise ValueError("Executable SHA-256 does not match the analyzed 8.24 build: " + digest)
            mappings = segments(stream)
            self.blocks = []
            for address, size in CODE_RANGES:
                offsets = [offset + address - base for base, offset, length in mappings
                           if base <= address and address + size <= base + length]
                if len(offsets) != 1:
                    raise ValueError("Original instruction range has no unique file mapping")
                self.blocks.append((address, read_at(stream, offsets[0], size)))

    def execute(self, opcode, operands, random_state=0):
        expected_count = 0 if opcode == 44 else 1 if opcode in (10, 11, 22, 25, 45) else 2
        if opcode not in HANDLERS or len(operands) != expected_count:
            raise ValueError("Only documented pure scalar handlers with at most six values are supported")
        if any(value != signed_word(value) for value in operands):
            raise ValueError("Operands must be signed Int32 words")
        if not 0 <= random_state <= MASK64:
            raise ValueError("Random state must fit UInt64")
        uc, reg = self.unicorn, self.registers
        machine = uc.Uc(uc.UC_ARCH_ARM64, uc.UC_MODE_ARM)
        for address, data in self.blocks:
            machine.mem_map(address, len(data))
            machine.mem_write(address, data)
        machine.mem_map(SWIFT_RETAIN & ~0xFFF, 0x1000)
        machine.mem_map(ARENA, 0x10000)
        args = list(operands) if opcode == 45 else [140, *operands]
        args += [0] * (7 - len(args))
        for address, width, fmt in ((RESOLVED, 8, "<q"), (RAW, 4, "<i")):
            machine.mem_write(address + 0x10, struct.pack("<Q", 7))
            for index, value in enumerate(args):
                machine.mem_write(address + 0x20 + width * index, struct.pack(fmt, value))
        machine.mem_write(SELF + 0x60, struct.pack("<Q", RAM_OBJECT))
        machine.mem_write(SELF + 0x78, struct.pack("<Q", random_state))
        machine.mem_write(FRAME + 0x160, struct.pack("<Q", SELF))
        machine.mem_write(FRAME + 0x110, struct.pack("<Q", 120))
        for name, value in (("X19", FRAME), ("X25", SELF), ("X26", RESOLVED),
                            ("X27", RAW), ("SP", ARENA + 0xF000), ("S10", 0x4F000000)):
            machine.reg_write(getattr(reg, "UC_ARM64_REG_" + name), value)
        machine.reg_write(reg.UC_ARM64_REG_FPCR, 0)
        result, trace = {}, []

        def visit(emulator, address, size, _):
            if address == SWIFT_RETAIN:
                emulator.reg_write(reg.UC_ARM64_REG_PC, emulator.reg_read(reg.UC_ARM64_REG_LR))
                return
            if address == RAM_STORE:
                result.update(status="word", word=signed_word(emulator.reg_read(reg.UC_ARM64_REG_X0)),
                              destination=emulator.reg_read(reg.UC_ARM64_REG_X1))
                emulator.emu_stop()
                return
            if address == SEED_FINISH and opcode == 45:
                result.update(status="state")
                emulator.emu_stop()
                return
            if not any(base <= address < base + length for base, length in CODE_RANGES):
                result.update(status="unexpected-address", address=hex(address))
                emulator.emu_stop()
                return
            instruction = next(self.decoder.disasm(bytes(emulator.mem_read(address, size)), address), None)
            if instruction is None:
                result.update(status="invalid-instruction", address=hex(address))
                emulator.emu_stop()
                return
            trace.append((hex(address), instruction.mnemonic, instruction.op_str))
            if instruction.mnemonic == "brk":
                result.update(status="trap", address=hex(address))
                emulator.emu_stop()

        machine.hook_add(uc.UC_HOOK_CODE, visit)
        try:
            machine.emu_start(HANDLERS[opcode], 0, timeout=100_000, count=1000)
        except uc.UcError as error:
            raise RuntimeError("ARM64 emulation failed inside the bounded handler") from error
        if result.get("status") not in ("word", "state", "trap"):
            raise RuntimeError("Handler exceeded its scope or budget: " + str(result))
        if result.get("status") == "word" and result["destination"] != 140:
            raise RuntimeError("Handler produced an unexpected RAM destination")
        result["random_state"] = struct.unpack("<Q", machine.mem_read(SELF + 0x78, 8))[0]
        result["instructions"] = len(trace)
        result["handler_va"] = hex(HANDLERS[opcode])
        return result

    def check(self, fixture):
        if fixture["executable_sha256"] != EXPECTED_SHA256:
            raise ValueError("Fixture has the wrong executable identity")
        results = []
        for case in fixture["cases"]:
            actual = self.execute(case["opcode"], case.get("operands", []), case.get("random_state", 0))
            for key, expected in case["expected"].items():
                if actual.get(key) != expected:
                    raise AssertionError(f"{case['name']}: {key} expected {expected!r}, got {actual.get(key)!r}")
            results.append({"name": case["name"], **actual})
        return {
            "executable_sha256": EXPECTED_SHA256, "versions": self.versions,
            "scope": "Original scalar handlers, synthetic resolved operands, FPCR=0; no model or application execution",
            "stub": {"address": hex(SWIFT_RETAIN), "behavior": "identity return, no reference count effects"},
            "instruction_blocks": [{"address": hex(address), "bytes": len(data),
                                    "sha256": hashlib.sha256(data).hexdigest()} for address, data in self.blocks],
            "passed": len(results), "cases": results,
        }


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("executable", type=Path)
    parser.add_argument("--fixture", type=Path, default=Path(__file__).with_name("scalar-oracle-fixture.json"))
    args = parser.parse_args()
    try:
        result = ScalarOracle(args.executable).check(json.loads(args.fixture.read_text()))
        print(json.dumps(result, indent=2))
    except (OSError, ValueError, RuntimeError, AssertionError) as error:
        parser.exit(1, f"error: {error}\n")


if __name__ == "__main__":
    main()
