# TinyML v8.24: ABI and integration contract

This is a reconstructed contract for one shipped build. The Kotlin implementation and synthetic ROM tests are separate from the evidence below; full compatibility with a real server ROM has not been established. See the [verification scope](../tinyml-isa-evidence.md) and [53-case scalar instruction oracle](../../tools/tinyml/ORACLE.md). Temporary disassembly paths are provenance references, not required repository files.

Source: Maple ARM64 executable from `yandex.music-v8.24-clean.ipa`. Maple SHA-256: `527a7a16292345aaa7ffb8a452f302dbd033428ec97c2d3700b251531c7f48bd`. Addresses below are unslid virtual addresses. Static evidence establishes the client contract. The later scalar oracle uses synthetic resolved operands; no real downloaded ROM, saved RAM, or full original application execution was available.

## Entry points

| Entry index | Role | Arguments | Invocation evidence |
|---|---|---|---|
| 0 | Initialize fresh RAM | `[]` | `0x102c5c4fc..0x102c5c510` |
| 1 | Start wave | Six Int32 words, below | `0x102c51dec..0x102c51dfc` |
| 2 | Next track | Seven Int32 words, below | `0x102c524bc..0x102c524cc` |
| 3 | Update downloads | `[ioBase, min(downloadCount,10000)]` | `0x102c517ec..0x102c51820` |

VM initializer: `0x102c5b788`; run: `0x102c56798`; start wrapper: `0x102c51688`; next wrapper: `0x102c52164`. The provider calls wrappers at `0x102c22fec` and `0x102c244f8`.

## ROM header

ROM and RAM contain signed Int32 words. Header indices are word indices, not byte offsets.

| ROM index | Meaning | Observed validation |
|---|---|---|
| 0 | Magic | `0x54455336` (little endian bytes `36 53 45 54`, ASCII `6SET`) |
| 1 | Format version | Exactly `0` |
| 8 | RAM word count `R` | `R > 128 && R < 0x800000` |
| 9 | PC RAM address | `0 <= value < R` |
| 10 | Stack pointer RAM address | `0 <= value < R` |
| 11 | IO buffer address `B` | `0 <= B < R` |
| 12 | IO buffer size `S` | `S >= 0 && B + S <= R` |
| 13 | Start stack RAM address | `0 <= value < R` |
| 14 | Code start unified address | `R <= codeStart < codeFinish` |
| 15 | Code finish exclusive unified address | `codeFinish <= R + ROM.count` |
| 16 | Global return RAM address | `0 <= value < R` |
| 17 | Entry table ROM index `E` | Original checks `0 <= E < R`, then slices ROM |
| 18 | Entry count `N` | `1 <= N <= 128` |
| 62 | Maximum stack pointer RAM address | `0 <= value < R` |

Evidence: initial count check `0x102c5b908`; magic/version `0x102c5b938..0x102c5b96c`; RAM count `0x102c5ba80..0x102c5bac0`; individual address validations `0x102c5bb08..0x102c5bc28`, `0x102c5bcbc..0x102c5bcc8`, `0x102c5be6c..0x102c5be78`, `0x102c5c0d0..0x102c5c0dc`; code range `0x102c5bd40..0x102c5bda4`; entry table `0x102c5bec4..0x102c5bf68`.

The original early guard admits `ROM.count >= 62`, but subsequently reads index 62 (`0x102c5c098..0x102c5c09c`). A safe port must require **at least 63 words** and verify the entire table `[E,E+N)` is within ROM before reading it. Table values become the VM entry point list (`0x102c5c088`). Complete initialization validation of every entry target was not established. The port should validate the requested target before execution.

Unified addresses: `[0,R)` denotes RAM; `[R,R+ROM.count)` denotes ROM at offset `address-R`. String lookup demonstrates the split at `0x102c5b2f4..0x102c5b338`; all writes must remain in RAM.

VM object fields: `+0x10 pcAddress`, `+0x18 stackPointerAddress`, `+0x20 startStackAddress`, `+0x28 ioBufferSize`, `+0x30 ioBase`, `+0x38 codeStart`, `+0x40 codeFinish`, `+0x48 globalReturnAddress`, `+0x50 maxStackPointerAddress`, `+0x58 entryPoints`, `+0x60 RAM`, `+0x68 ROM`. Field `+0x78` receives a UInt64 based on current Date seconds multiplied by 1000 (`0x102c5c0e4..0x102c5c154`); precise RNG stepping belongs to the opcode evidence.

## Fresh initialization and RAM restore

1. Supplied saved RAM is considered only when its count equals header `R` (`0x102c5c188..0x102c5c18c`).
2. Compare its prefix `[0,B)` with ROM prefix `[0,B)` (`0x102c5c190..0x102c5c208`, comparison `0x102c5c2cc..0x102c5c318`).
3. If equal, install supplied RAM and return; entry 0 is **not run again** (`0x102c5c28c..0x102c5c2c4`).
4. Missing, wrong-sized, or prefix-mismatched RAM takes the fresh path. Allocate `R` zero words (`0x102c5c370..0x102c5c398`), copy ROM prefix `[0,B)` into RAM `[0,B)` (`0x102c5c3c0..0x102c5c4d8`), invoke entry 0 with zero arguments (`0x102c5c4fc..0x102c5c510`).

The original checks the copy count against 23 bits (`0x102c5c3c4..0x102c5c3c8`). A safe port also checks `B <= ROM.count` before both comparison and copy, and uses overflow-safe arithmetic for every range. Program-hash matching is an additional integration guard, not a demonstrated original header rule.

## Start ABI

Let `D` be the optional server-data Int32 array, `d=D.count` or zero, `P` optional played-track records, `n=min(P.count,256)` or zero, `B=ioBase`. The last `n` played records are used. Start creates six zero arguments first (`0x102c5183c..0x102c51858`).

| Arg | Value | Notes |
|---|---|---|
| 0 | `B` if `D` is nonempty, else `0` | Data pointer |
| 1 | `d` | No independent data-count cap observed |
| 2 | `B+d` if `P != null`, else `0` | Played track IDs pointer |
| 3 | `B+d+n` if `P != null`, else `0` | Played artist IDs pointer |
| 4 | `n` | Played count |
| 5 | `B+d+2*n` | Seed string pointer |

A nonnull **empty** played array still sets args 2/3 to `B+d`; only null leaves them zero (`0x102c51900`, `0x102c51948`, `0x102c51978`, `0x102c5198c`). Optional empty server data leaves args 0/1 zero (`0x102c5186c`).

RAM writes before entry 1:

- `RAM[B:B+d] = D`; wrapper `0x102c51864..0x102c518e4`.
- `RAM[B+d:B+d+n] = tail(P,n).trackId`.
- `RAM[B+d+n:B+d+2*n] = tail(P,n).artistId`, using `-1` when artist is missing. Played count/tail and writes: `0x102c51904..0x102c51a74`.
- Serialize each seed as `type + ":" + tag`, join with `";"` (`0x102c53cf8`, `0x102c53d48..0x102c53e20`). Convert to UTF8, keep at most 1023 bytes, write **each byte as a separate Int32 word**, append zero. This is not four packed bytes per word. Encoding/write evidence: `0x102c51ad8..0x102c51af8`, `0x102c51bd8..0x102c51bec`, `0x102c51c24..0x102c51c68`, zero `0x102c51d68..0x102c51d84`.

Before this, when optional downloads are supplied, copy the **first** `min(count,10000)` IDs into `RAM[B:...]` and call entry 3 `[B,n]`; those IO words are subsequently reused for start. Cap `0x102c51714..0x102c51724`, writes `0x102c51760..0x102c517b4`, entry3 `0x102c51820`.

After entry 1:

- Tracks are exactly `RAM[B:B+2]`, a hard-coded two-word slice (`0x102c51e74..0x102c51ea4`).
- Session string pointer is `RAM[B+2]` (`0x102c51e14..0x102c51e34`), batch string pointer is `RAM[B+3]` (`0x102c51e40..0x102c51e68`). Strings decoded at `0x102c51fa4`, `0x102c51fe0`.
- Telemetry helper is called with offset `4` (`0x102c51f68..0x102c51f74`); its unusual exact behavior is described below.
- Reflection result shape: `tracks:[Int32], telemetry:[Int32], sessionId:String, batchId:String`.

## Next ABI and feedback

Let `n=min(feedback.count,256)` and select the **last** `n` records (`0x102c521b0..0x102c52253`). Run entry 2 with:

```text
[id0, id1, B, B+n, B+2*n, B+3*n, n]
```

Argument allocation/writes: `0x102c521ac..0x102c52224`; entry invocation `0x102c524bc..0x102c524cc`. Provider logs suggest last-track/queued-track meaning for `id0/id1`; exact queue conventions still require provider-level verification.

Feedback RAM is column-major (`0x102c523f4..0x102c52480`):

| Range | Word |
|---|---|
| `[B,B+n)` | Unix timestamp in seconds |
| `[B+n,B+2*n)` | Track ID as Int32 |
| `[B+2*n,B+3*n)` | Type code |
| `[B+3*n,B+4*n)` | Float32 bit pattern of played seconds |

Type codes: `Started=2, Finished=3, Skip=4, Like=5, Dislike=6, Unlike=7, Undislike=8`. Only Finished/Skip/Dislike convert `totalPlayedMs:Int64` to Float32 then divide by 1000; other types use zero played duration. Conversion: `0x102c542d0`; metadata/accessors `0x102c55ae4..0x102c55b5c`, descriptors `0x1063991c0..0x1063992b0`. Arbitrary Long overflow/clamping behavior was not established; reject IDs/timestamps that cannot fit the target ABI instead of silently truncating them.

After entry 2: track=`RAM[B]` (`0x102c524d8..0x102c524ec`); batch pointer=`RAM[B+1]` (`0x102c524fc..0x102c5251c`), decoded `0x102c52554`; telemetry helper offset=`2` (`0x102c5252c..0x102c52538`). Result shape: `track:Int32, telemetry:[Int32], batchId:String`.

## String and telemetry details

String helper `0x102c5b2ac` chooses RAM or ROM by unified pointer, scans to zero up to 8192 words, and requires an in-bounds terminating zero (`0x102c5b354..0x102c5b394`). Each Int32 is narrowed to its **low byte** (`strb` at `0x102c5b5c0`), then decoded using Swift UTF8Repairing (`0x102c5b644`). Literal `%s` is replaced by `%@` (`0x102c5b65c..0x102c5b6a4`).

Telemetry helper `0x102c53e58` reads `count=RAM[B+offset]`, calculates `end=B+offset+count`, checks `end>=0 && end<B+ioBufferSize` (`0x102c53e74..0x102c53ecc`), then calls the slice helper with **start=0, end=end** (`0x102c53edc..0x102c53ee8`). This yields the RAM prefix `[0,end)`, not an intuitive payload after the count word. Preserve this as an explicit observed quirk; do not claim a corrected payload slice is original-compatible without original-runtime evidence.

The Kotlin port preserves that prefix and charges its length to the work budget
before allocating the output list, then checks cancellation every 1024 copied
words. These are host safety limits, not additional native layout rules.

## Persistence and network representation

RAM writer `0x102c54c58` emits Int32 count followed by all RAM Int32 words, four bytes each (`0x102c54e40..0x102c54e9c`). Native ARM64 byte order is little endian; no byte swap is observed. It constructs `state_temp_<UUID>` (`0x102c54db8..0x102c54e28`) and final `state.bin` (`0x102c54edc..0x102c54efc`), then performs filesystem replacement/move. Provider directories are `<base>/ml_files` and `<base>/ml_cache` (`0x102c25f38..0x102c26098`, `0x102c26340..0x102c26374`).

Static API models establish:

- `/rotor/get-offline-recommender`: request string-ID arrays `autoCachedLikedTracks`, `autoCachedRecommenderTracks`, `userCachedTracks`; response `offlineRecommenderSource:Int32[]`.
- `/rotor/get-cache-recommendation`: optional `programData:Int32[]` with additions/deletions/schedule.
- Program is stored under preference key `kProgram`, not a proven `program.bin`. Getter/setter `0x100c974a4 / 0x100c9756c`. Program saved timestamp is **local Date()**, removed when program becomes nil (`0x100c9766c`); it is not proven server creation time.
- Session payload is separately stored as `ServerDataInfo(sessionId,batchId,serverData:Int32[],timestamp)`; getter/setter `0x100c97a6c / 0x100c97e78`.

Further static tracing establishes `POST /rotor/get-offline-recommender` with
`Content-Type: application/json` and the three string-ID arrays above. The response
is `result.offlineRecommenderSource:[Int32]`. Request metadata is at file offset
`0x6707d84`, endpoint `0x106b4ef90`, API function `0x100bc28e0`, JSONEncoder call
`0x100bc2968`, factory `0x100be5690 → 0x100be3e20`, POST construction
`0x100be4144..0x100be4148`, serializer call `0x100be4168`, JSON body helper
`0x100c04d34`, and default Content-Type `0x100c04e98..0x100c04ed8`. Response
metadata is at file offset `0x6707db8`; converter `0x100bc3b18 → 0x100a8fb80`
unwraps `result` at `0x100a8fce4..0x100a8fcf8`, then parses `[Int32]` at `0x100a903ec`.

An online batch contains optional `offlineRecommenderData:[Int32]` directly next
to `batchId` and `sequence`. Parser `0x100bae0d4..0x100bae31c`, key xref
`0x100bae198..0x100bae19c`, generic parse call `0x100bae1d4`, and type mangling
`0x1064947b6` establish the direct array. Failure is cleared to nil at
`0x100bae1d8..0x100bae1ec`; missing/invalid optional data does not invalidate the
batch. Constructor `0x1009125d0` receives this array for sequence items.

Exact runtime authorization/client headers, timestamp wire formats, real ROM
bytes, and server-data semantics remain unverified. YaWave uses its existing API
transport and `desktop=true`; this is not evidence of the original iOS header set.
Do not identify serverData or the program as conventional neural network weight
tensors from these fields alone.

## Project integration contract

The Kotlin port implements this boundary in `TinyMlProgram`, `TinyMlVm`,
`TinyMlWave` and `TinyMlOfflineRecommender`. Its UID-scoped OfflineWaveSnapshot
stores `program`, `programSavedAtMs`, `programHash`, `machineState`,
`machineStateProgramHash`, `appliedFeedbackEventId`, server-data/session/batch
metadata and a capped feedback queue. The recommender takes current candidate
tracks and excluded IDs. These implementation choices have synthetic tests,
without proof of complete native session parity.

1. Validate the ROM header/ranges before allocation. Enforce explicit memory and instruction-step budgets and cancellation; unsupported opcodes or malformed addresses abort the invocation.
2. Restore RAM only for matching UID/program hash and exact header count/prefix; otherwise use fresh init entry 0. The general ROM parser permits 1–128 entries. The wave adapter requires at least four and validates targets 0–3 against the code range before installation; each invocation checks the requested entry.
3. Build download/start/feedback buffers with overflow-safe bounds against both RAM and the declared IO capacity. Original wrappers rely on word-access checks; stronger preflight bounds are a safe integration decision.
4. Treat output IDs as candidates: map Int32 IDs to the current local eligible tracks and apply exclusions. Fall back to the existing shuffle when program execution fails, the program is absent, or the output is ineligible. Original fallback evidence: provider `0x102c21164`, shuffle-fallback log `0x102c21560`.
5. Persist successful RAM and feedback acknowledgement together in one store update. Advance `appliedFeedbackEventId` only after a successful accepted execution/state commit. Never acknowledge feedback after a failed invocation.
6. Keep Float32 bit transport exact. Test at least fresh/restore parity, each entry buffer, output rejection, malformed header/table/IO, step limit, and feedback replay. Synthetic bytecode proves implementation behavior; compatibility with an actual downloaded program remains unverified until a real fixture is available.

## Evidence files

`/tmp/ym824-offline-wave/tinyml_start_disasm_annotated.txt`, `tinyml_focused_disasm_annotated.txt`, `offline_metadata_report.md`, `storage-findings.md`, and `REPORT-RU.md`. For opcode semantics see [scalar/control ISA](scalar-isa-spec.md) and [vector/matrix ISA](vector-isa-spec.md).
