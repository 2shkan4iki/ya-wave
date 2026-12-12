#!/usr/bin/env python3
"""Extract address-only TinyML dispatch evidence from the pinned Music 8.24 build."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import struct
import tempfile
import zipfile

EXPECTED_SHA256 = "527a7a16292345aaa7ffb8a452f302dbd033428ec97c2d3700b251531c7f48bd"
TABLES = (("a", 0x102C5AD68, 0x102C574AC), ("b", 0x102C5ABCC, 0x102C575A4))
CASE_COUNT = 103


def sha256(stream):
    stream.seek(0)
    digest = hashlib.sha256()
    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
        digest.update(chunk)
    return digest.hexdigest()


def read_at(stream, offset, size):
    stream.seek(offset)
    data = stream.read(size)
    if len(data) != size:
        raise ValueError("Truncated executable")
    return data


def segments(stream):
    header = struct.unpack("<8I", read_at(stream, 0, 32))
    if header[0] != 0xFEEDFACF or header[1] != 0x0100000C:
        raise ValueError("Expected a thin little-endian arm64 Mach-O")
    count, command_bytes = header[4:6]
    if command_bytes > 1024 * 1024 or count > command_bytes // 8:
        raise ValueError("Invalid Mach-O load command bounds")
    commands = read_at(stream, 32, command_bytes)
    offset = 0
    result = []
    for _ in range(count):
        if offset + 8 > len(commands):
            raise ValueError("Truncated load command")
        kind, size = struct.unpack_from("<II", commands, offset)
        if size < 8 or offset + size > len(commands):
            raise ValueError("Invalid load command size")
        if kind == 0x19:  # LC_SEGMENT_64
            if size < 72:
                raise ValueError("Truncated segment command")
            vmaddr, _, fileoff, filesize = struct.unpack_from("<4Q", commands, offset + 24)
            result.append((vmaddr, fileoff, filesize))
        offset += size
    return result


def extract(stream, input_digest, member=None):
    executable_digest = sha256(stream)
    if executable_digest != EXPECTED_SHA256:
        raise ValueError("Executable SHA-256 does not match the analyzed 8.24 build: " + executable_digest)
    mappings = segments(stream)
    output_tables = []
    targets = []
    for name, table_va, branch_base in TABLES:
        offsets = [fileoff + table_va - va for va, fileoff, size in mappings
                   if va <= table_va and table_va + CASE_COUNT * 4 <= va + size]
        if len(offsets) != 1:
            raise ValueError("Dispatch table has no unique file-backed mapping")
        raw = read_at(stream, offsets[0], CASE_COUNT * 4)
        displacements = struct.unpack("<103i", raw)
        table_targets = [branch_base + value for value in displacements]
        if any(value % 4 or not 0x102C56798 <= value < 0x102C5ABCC for value in table_targets):
            raise ValueError("Dispatch target leaves the observed run function")
        targets.append(table_targets)
        output_tables.append({
            "name": name, "table_va": hex(table_va), "file_offset": hex(offsets[0]),
            "branch_base_va": hex(branch_base), "byte_count": len(raw),
            "sha256": hashlib.sha256(raw).hexdigest(),
        })
    return {
        "input_sha256": input_digest, "archive_member": member,
        "executable_sha256": executable_digest, "case_count": CASE_COUNT,
        "tables": output_tables,
        "cases": [{"opcode": i + 1, "dispatch_a_va": hex(targets[0][i]),
                   "dispatch_b_va": hex(targets[1][i])} for i in range(CASE_COUNT)],
        "coverage": "Address-only static dispatch evidence; no opcode semantics or runtime equivalence claim",
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("input", type=Path, help="Original IPA or extracted Maple executable")
    parser.add_argument("--member", default="Payload/Maple.app/Maple", help="Exact executable member inside an IPA")
    args = parser.parse_args()
    try:
        with args.input.open("rb") as source:
            input_digest = sha256(source)
            source.seek(0)
            if zipfile.is_zipfile(source):
                with zipfile.ZipFile(source) as archive, tempfile.TemporaryFile() as executable:
                    matches = [entry for entry in archive.infolist() if entry.filename == args.member]
                    if len(matches) != 1 or matches[0].file_size > 512 * 1024 * 1024:
                        raise ValueError("Expected one executable archive member of at most 512 MiB")
                    with archive.open(matches[0]) as member_stream:
                        shutil.copyfileobj(member_stream, executable, 1024 * 1024)
                    result = extract(executable, input_digest, args.member)
            else:
                result = extract(source, input_digest)
        print(json.dumps(result, indent=2))
    except (OSError, ValueError, zipfile.BadZipFile, KeyError, RuntimeError) as error:
        parser.exit(1, f"error: {error}\n")


if __name__ == "__main__":
    main()
