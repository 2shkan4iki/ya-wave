# TinyML 8.24 scalar/control ISA

This is a reconstructed contract for one shipped build. The Kotlin implementation
and synthetic ROM tests are separate from the evidence below. See the
[verification scope](../tinyml-isa-evidence.md) and
[53-case scalar instruction oracle](../../tools/tinyml/ORACLE.md). Temporary
disassembly paths are provenance references, not required repository files.

Artifact Maple SHA256 527a7a16292345aaa7ffb8a452f302dbd033428ec97c2d3700b251531c7f48bd.
Source /tmp/ym824-offline-wave/tinyml_focused_disasm_annotated.txt. All VAs below have prefix `0x102c`. Numbering from [the dispatch evidence](../tinyml-isa-evidence.md) supersedes early notes that misassociated handlers.

## Arguments and scalar table

a0..a6 are decoder-resolved Int32 words; float f(a) means Float32.fromBits(a). Ordinary scalar destinations are RAM[a0], never ROM; common store58cc8..58cdc. Decoded address array has signextended Int64 a values. Input args already resolved by addressing modes.

Minimum n is consumed operands, not a proven bytecode arity restriction. Original arrays initialize seven zero entries, so missing encoded args can read zero; strict arity validation is a safety deviation.

|op|n|handler|effect|
|---:|---:|---|---|
|1|3|58514|wrapping a1+a2;5855c|
|2|3|5839c|f(a1)+f(a2);583e0|
|3|3|581bc|wrapping a1-a2;581fc|
|4|3|58424|f(a1)-f(a2);58468|
|5|3|57fd4|wrapping a1*a2;58014|
|6|3|58778|f(a1)*f(a2);587bc|
|7|3|5810c|signed division trunc toward0; zero and MIN/-1 trap5814c..64|
|8|3|58170|Float32 division IEEE;581b4|
|9|3|58874|signed remainder;zero and MIN%-1 trap588b4..cc|
|10|2|57dc8|Float32->Int32 checked trunc toward0|
|11|2|57f0c|signed Int32->Float32;57f3c|
|12|3|586d8|signed a1>a2 ->1/0;58718|
|13|3|58994|f(a1)>f(a2);NaN false;589d8|
|14|3|58728|signed a1>=a2;58768|
|15|3|57cc4|f(a1)>=f(a2);NaN false;57d08|
|16|3|58944|a1==a2;58984|
|17|3|57c74|f(a1)==f(a2);NaN false;57cb8|
|18|3|58688|a1!=a2;586c8|
|19|3|57d48|f(a1)!=f(a2);NaN true;57d8c|
|20|3|58820|a1 AND a2;58868|
|21|3|57f84|a1 OR a2;57fcc|
|22|2|57f44|bitwise NOT a1;57f7c|
|23|3|587c4|signed-count left shift, below|
|24|3|58b0c|signed-count arithmetic right shift, below|
|25|2|57d14|RAM[a0]=a1 raw word|
|26|1|57d98|PC=a0 absolute target|
|27|3|583e8|if signed a0>a1 then PC=a2|
|28|3|58cec|if f(a0)>f(a1) then PC=a2;NaN skips|
|29|3|5801c|if signed a0>=a1 then PC=a2|
|30|3|57b20|if f(a0)>=f(a1) then PC=a2;NaN skips|
|31||5a958|invalid|
|32|2|58b5c|expf(f(a1));58b8c|
|33|2|5864c|logf(abs(f(a1)));5867c..80|
|34|2|57994|sinf(f(a1));579c4|
|35|2|58c94|cosf(f(a1));58cc4|
|36|2|57b94|atanf(f(a1));57bc4|
|37|2|579cc|log(level=a0,message=readString(a1))|
|38|3|57bcc|log(level=a0,format=readString(a1),arg=a2 Int32)|
|39|3|58564|log(level=a0,format=readString(a1),arg=f(a2) Float32)|
|40|3|58b94|log(level=a0,format=readString(a1),arg=readString(a2))|
|41|4|57e3c|log(level=a0,format=readString(a1),args=a2,a3 Int32)|
|42|2|589e4|ALWAYS readString(a1), then if a0==0 throw assertion message|
|43|1|58a38|RAM[a0]=trunc(current Unix seconds), checked Int32|
|44|1|58db0|RAM[a0]=SplitMix64 next low31|
|45|1|58ae8|randomState=zeroextend(a0);negative traps58afc->5ab60|
|46|7|58d28|copy a1..a6 raw words into RAM[a0..a0+5] via5ca54|

Op10: reject NaN/infinity, permit f>=-2147483648 and f<2147483648; truncate toward0 (57df8..57e28). Lower comparison constant Float0xcf000001=-2147483904 and rejects <=. Upper Float0x4f000000 loaded at56b9c. Op43 Double seconds rejects nonfinite and <=-2147483649 or >=2147483648, then truncates58a8c..58ac4. Integer arithmetic traps use BRK; safe implementation should VM-fault. Float division preserves IEEE infinity/NaN. Platform libm transcendental last-bit parity with JVM is unverified.

## Shifts and jumps

SHL23(v,n):n>=32 ->0;n<=-32 ->v>>31;n>=0 ->v shl n;n<0 ->v shr -n.
ASR24(v,n):n>=32 ->v>>31;n<=-32 ->0;n>=0 ->v shr n;n<0 ->v shl -n.
Handle extrema before negation (Int.MIN count). Evidence587c4,58b0c,59da0,5a0f8,5a10c,5a628..5a66c.

Decoder preadvances PC by argc+1 (573e8..57418). Taken27–30 write arg2 to RAM[pcAddress] via58054; false path57b58..57b90 preserves advanced PC.26 writes a0. Opcode0 is invalid via unsigned opcode-1 table bounds; it is NOT halt.

Normal halt uses PC=0 outside code:56a94..56b48 checks PC==0 and5a67c..5a698 returns RAM[VM+0x48]. Code valid range is VM+0x38<=PC<VM+0x40. Other outside PCs error. Steps VM+0x88 reset0 at56a18,++56c18..24, reject>0xffffff (16,777,215) at56c28..30. Stack guard56c34..5c reads RAM[VM+0x18], rejects SP>=VM+0x50. Lower guard not established in this fragment.

## RNG

State VM+0x78, wrapping64 and logical right shifts,58dc8..58e24:
state+=0x9e3779b97f4a7c15
z=(state xor state>>>30)*0xbf58476d1ce4e5b9
z=(z xor z>>>27)*0x94d049bb133111eb
result=low32(z xor z>>>31)&0x7fffffff

45 permits signed Int32>=0 and replaces state. Default seed, reset and snapshot semantics belong constructor/wrappers and are not established here.

## Strings/logs37–42

readString5b2ac chooses RAM if address<RAMcount, otherwise ROM subtract RAMcount; negative/invalid base errors. Nonzero word scan5b348..370 max8192; requires an in-range zero terminator5b37c..394.8192 nonzero words allowed if following word zero. Each Int32 contributes low8 bits (strb5b5c0), UTF8 repairing5b644 replaces bad bytes. Then literal percent-s is replaced with percent-at for Foundation formatting5b65c..5b6a4.

log5b6d8 ignores level<1 or level>VM+0x70, otherwise forwards.37–41 decode strings/format before filtering and write no RAM.42 reads message even if a0 true. Foundation formatting may differ from Java Formatter; common integer/float/string formats need deliberate mapping or unsupported handling.

## Memory

Read helper5af04 invalid index logs/returns0; write565c0 invalid index logs/no-op. Scalar destinations validated separately57458..94,69–71 at5754c..8c. Port with strict memory errors tightens raw helper semantics; document that safety boundary.

##64–67

Unified source selects RAM/ROM once by base; source strides remain within selected memory.5c664 subtracts RAMcount iff source>=RAMcount. Bounds use checked64 multiply/add. Original conservative preflight checks start+count*stride<=size, not start+(count-1)*stride. Explicit count>=0/base>=0. Negative stride not globally rejected, but element checks may log zero/no-op. Zero stride repeats index; in-place transform compounds.

64 n3,handler57950/helper5ca54:copy source unified a1 into RAM[a0],count a2 raw Int32. Count>=0 and<2^23, checked source/dest base+count. Retained COW source slice gives snapshot overlap semantics. Preflight5ca70..5cacc, slice replacement5cbc0..5cbdc.

65 n4,handler57a1c/helper5cc00:for i in0..<a2 RAM[a0+i*a1]=a3. Preflight5cc24..78;store5cdfc..5ce5c.

66 n5,handler58470/helper5cedc:for i in0..<a2 idx=a0+i*a1;RAMf[idx]=f(a3)*RAMf[idx]+f(a4). Float32 multiply then add separately5cfe0..5cffc;no FMA.

67 n7,handler58090/helper5d170:for i in0..<a4 dest=a0+i*a1,src=a2+i*a3;RAMf[dest]=f(a5)*RAMf[dest]+f(a6)*sourcef. Two separate Float32 multiplies then add5d2dc..5d2fc. Source selects memory at a2 and offset helper;dest/source affine iteration sequential;deep snapshot not established for same RAM wrapper. Call mapping59bd4..59bf4;preflight5d1a0..5d250. s10 destination,s0 source,s9=a5,s8=a6.

Ops 47–49 and 68+ are described in the [vector/matrix ISA](vector-isa-spec.md);
entry buffers are in the [ABI contract](tinyml-abi-spec.md). No real ROM/program
dump or full original runtime fixture was supplied; static semantics do not
establish full recommendation parity.
