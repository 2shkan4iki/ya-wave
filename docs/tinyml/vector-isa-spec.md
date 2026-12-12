# TinyML v8.24 vector and matrix ISA

Static reconstruction from /tmp/ym824-offline-wave/tinyml_focused_disasm_annotated.txt. Maple SHA256 527a7a16292345aaa7ffb8a452f302dbd033428ec97c2d3700b251531c7f48bd.

Vector/matrix helpers have synthetic Kotlin tests, but no native vector oracle
or production ROM comparison is available. See the [verification scope](../tinyml-isa-evidence.md),
[scalar/control ISA](scalar-isa-spec.md) and [ABI contract](tinyml-abi-spec.md).
The [native oracle](../../tools/tinyml/ORACLE.md) covers 53 scalar cases only.
Temporary disassembly paths are provenance references, not required repository files.

## Conventions

rN = resolved signed Int64 argument N (x26 array, offset 0x20+8*N). wN = raw signed Int32 argument N (x27 array, offset 0x20+4*N). fN = Float32 with bit pattern wN. Float reads reinterpret Int32 words unless explicitly numeric conversion.

Source address wN selects RAM when signed wN<RAM.count; else ROM. Offset is wN for RAM, wN-RAM.count for ROM. Negative raw address selects RAM and subsequently fails negative-start check. Helper 0x102c5c664 normalizes it.

Common vector validation: n>=0, start>=0, checked signed Int64 start+n*stride<=memory.count. IMPORTANT: n*stride, NOT (n-1)*stride. Stride is generally not independently required nonnegative; a negative stride may pass coarse validation and later access OOB. Address overflow traps (Swift brk), does not wrap.

Ordinary OOB read helper 0x102c5af04 logs and returns zero; OOB write helper 0x102c565c0 logs and does no write. Coarse range failure throws VM error discriminator 2. Specialized indirect operations additionally throw on invalid computed indices as below. A host adaptation may surface native traps as controlled VM errors, but must not silently wrap.

Unless snapshot is explicit, source/destination aliasing uses live memory and increasing loop order. Retaining a memory object does not snapshot its array. All shown Float32 arithmetic rounds after each product/add; do not use FMA.

## Dispatch / argc

|op|min argc|helper|operation|
|---|---:|---|---|
|47|1|handler592a8|elapsed microseconds|
|48|1|handler59468|version/build value|
|49|1|handler5949c|configured self+0x70 value|
|64|3|5ca54|contiguous word copy|
|65|4|5cc00|fill|
|66|5|5cedc|affine|
|67|7|5d170|scaled vector addition|
|68|5|5d5e8|multiply|
|69|6|5da48|dot|
|70|4|5de98|sum|
|71|5|5e11c|p-norm|
|72|7|5e400|indexed affine update|
|73|7|5e734|gather|
|74|7|5c6b8|argsort|
|75|5|622b8|snapshot reorder|
|76|5|62828|argmin/max|
|77|3|62c40|reverse|
|78|7|62e5c|lower_bound|
|80–84|4|63300|scalar/index transform|
|90–96|3|63928|unary transform|
|100|6|64368|GEMV|
|101|6|64a80|GER|
|102|7|65294|GEMM|
|103|3|65cd8|transpose|

All helper address prefixes are 0x102c. Corrected associations: helper5e734 is73, not100; 103 is transpose, not argsort. Invalid observed opcodes include31,50–63,79,85–89,97–99. Dispatch table B rejects47–49, and adds guards for76/78 destinations and100–102 descriptors. Entry-mode selection belongs to the ABI reconstruction.

## 47–49

All write RAM[r0]. 47 = low Int32 of (uptimeNanoseconds-startNs)/1000, unsigned checked subtraction. 48 = word0x01350115 (20250901). 49 reads self+0x70, checked converts Int64 to Int32, writes. Constructor evidence identifies this field as supplied log verbosity/configuration; do not label it step count. Evidence47 592a8..5932c,48 59468..59498,49 5949c..594f4.

## 64–68

64 args [r0 dst,w1 srcAddress,r2 n]. Copy n raw words contiguously. 0<=n<=8388607; nonnegative starts; checked ends within both memories. Retained Swift source array while replacing destination subrange gives snapshot/memmove overlap semantics. Evidence5ca54 and5cb9c..5cbdc.

65 args [r0 start,r1 stride,r2 n,r3 value]. Validate RAM vector; when n>0 require value fit Int32; RAM[start+i*stride]=Int32(value). Zero length skips value conversion. Value is RESOLVED. Evidence57a1c..57a94,5ccb8..5cccc,5ce58.

66 args [r0 start,r1 stride,r2 n,f3 scale,f4 bias]. Validate RAM vector; dstFloat=Float32(Float32(scale*oldFloat)+bias). Evidence58470..58504,5cfe8 fmul,5cfec fadd.

67 args [r0 dst,r1 dstStride,w2 srcAddress,r3 srcStride,r4 n,f5 alpha,f6 beta]. Validate both vectors; each dst=Float32(Float32(alpha*oldDst)+Float32(beta*src)). IMPORTANT f5 multiplies destination, f6 source. Live overlapping accesses. Evidence58090 continuing59b44..59bf4; helper5d170,oldDst load5d33c,source load5d2dc,arithmetic5d2e4..5d2ec.

68 args [r0 dst,r1 dstStride,w2 srcAddress,r3 srcStride,r4 n]. Validate both vectors; each dstFloat=Float32(oldDstFloat*srcFloat). Evidence59230,59dfc..59e7c,5d5e8 product5d74c.

## 69–71

69 args [r0 result,w1 A,r2 aStride,w3 B,r4 bStride,r5 n]. Validate both vectors. Float64 accumulator starts+0; each product rounds Float32, then widens and adds in Float64. Narrow final sum to Float32, write bits to RAM[result]. Empty result+0. Evidence588dc,59c3c..59d94,5da48.

70 args [r0 result,w1 src,r2 stride,r3 n]. Validate source. Sum widened Float32 elements in Float64, narrow once at end; empty+0. Evidence58e34..58f14,5de98.

71 args [r0 result,w1 src,r2 stride,r3 n,f4 p]. Validate source. Widen p and elements to Float64. For p bits1.0f sum abs(x); p bits2.0f sum x*x in Float64; otherwise sum pow(abs(x),p). Final Float32(pow(sum,1.0/p)). Empty still evaluates pow(0,1/p). No p>0 guard; zero/negative/NaN/infinite p follows IEEE/libm. Evidence576b8..577a8;5e250,5e368..5e384,5e3b4..5e3c4.

## 72–78

72 args [r0 dst,r1 dstStride,w2 indices,r3 idxStride,r4 n,f5 scale,f6 bias]. Validate destination and index-source vectors with n. For i: idx=read signed Int32 index; OOB index-source logs/yields0. Compute checked address=dst+idx*dstStride. Throw if address<0 or address>=RAM.count. Update RAMf[address]=Float32(Float32(scale*old)+bias). Repeated indices update repeatedly, no snapshot. Evidence58208..5833c,5e588,5e694..5e6c4,5e6d8..5e6e0.

73 args [r0 dst,r1 dstStride,w2 src,r3 srcStride,w4 indices,r5 idxStride,r6 n]. Validate dst/src/index coarse vectors with n. For each i require 0<=idx<sourceMem.count (raw index compared to memory count, not n). Write raw source word at src+idx*srcStride to dst+i*dstStride. Invalid idx throws. Transformed source address OOB takes ordinary logged-zero path. Live accesses. Evidence57828..5794c,599a0..59a30,5e734.

74 args [w0 src,r1 srcStride,r2 dst,r3 dstStride,r4 n,r5 direction,w6 type]. Requires0<=n<RAM.count STRICT; then source/destination coarse bounds. Argsort index list0..<n by scaled source keys. type>0: signed Int32 values widened and multiplied by Int64 direction with checked Int64 overflow. type<=0: Float32 values multiplied by numeric Float32(Int64 direction), ordered less-than comparator. +1 ascending,-1 descending,0 equivalent keys except NaNs. Output indices as Int32 words. Specialized insertion/merge sort helpers6027c float/61dd4 integer. Insertion strict comparisons preserve ties; exact global tie/NaN order through all merge paths remains unproved. Stable finite-key sort is the supported reconstruction choice. Evidence58f90..590b4,5c720..5c724 strict n,5c868 type.

75 args [r0 dst,r1 dstStride,w2 indices,r3 idxStride,r4 n]. Validate dst/index vectors. Allocate temp words n. First pass idx=read indices[idxStart+i*idxStride]; address=checked(dst+idx*dstStride), THROW if outside RAM; temp[i]=RAM[address]. Index-source OOB logs/yields0. Second pass RAM[dst+i*dstStride]=temp[i] via ordinary writes. All destination reads precede any writes. Indices need not be permutation and are checked through address, not against n. Evidence59100..591f8,622b8,623e0..62400 alloc,62450..62458 index,62560..625b0 read,6273c..627ac write.

76 args [r0 result,w1 src,r2 stride,r3 n,r4 direction]. Validate vector. Empty=-1,one=0. best initially0. Replace only when Float32(candidateFloat*Float32(direction))<Float32(bestFloat*Float32(direction)). +1 min,-1 max,0 keeps0; first tie retained; unordered does not replace. Checked Int32 output. Evidence62828,62908..62920,6292c,62950..6295c.

77 args [r0 start,r1 stride,r2 n],RAM. Validate vector, swap raw words i and n-1-i for i<floor(n/2). Evidence57aa4,62c40.

78 args [r0 result,w1 src,r2 stride,r3 n,w4 value,w5 direction,w6 type]. Validate vector. lo=0,hi=n; mid=lo+(hi-lo)/2. type>0 compares CHECKED INT32 products sourceInt*direction and valueInt*direction; overflow traps. Otherwise compares Float32 products of source/value bit reinterpretations times numeric Float32(direction). If lhs<rhs lo=mid+1 else hi=mid; NaN goes else. Empty0. CheckedInt32 output. Evidence62e5c,63128 checked Int32 family.

## 80–84

Args [r0 start,r1 stride,r2 n,w3 scalar],RAM, common bounds, i increasing.

80: word Int32(scalar+Int32(i)) WRAPPING addition, but i checked Int32.
81: Float32 numeric Int32(scalar)+Float32(UInt64(i)); scalar NOT bit reinterpretation. Evidence633e4 scvtf s9,w9.
82: Float32 1.0f/Float32(oldFloat+Float.fromBits(scalar)).
83: float1.0f if ordered oldFloat>=Float.fromBits(scalar),else float0.0f. NaN false.
84: integer1 if signed oldInt>=scalar,else integer0.

Evidence helper63300. Float1 and integer1 have different bit patterns.

## 90–96

Args [r0 start,r1 stride,r2 n],RAM,common bounds.

90: raw word &0x7fffffff; preserves NaN payload except sign.
91: expf(oldFloat).
92: logf(abs(oldFloat)).
93: Float32 to Int64 truncation toward zero, then low32 word; NOT checked Float32->Int32. Reject NaN/inf/outside Int64 bounds. Assembly requires value>Float.fromBits(0xdf000001) and value<Float.fromBits(0x5f000000),then fcvtzs x0,s0.
94: numeric signedInt32->Float32.
95: ReLU: ordered oldFloat>=0 preserves raw word;else zero. Preserves negative0;NaN->0.
96: ELU alpha1: ordered oldFloat>=0 preserves raw word;else Float32(expf(oldFloat)-1.0f). NaN goes expf.

Evidence63928,90 at641e8,92 at640dc. Libm low-bit equivalence across iOS/JVM is not established statically.

## 100–102 matrices

Column-major. Coefficients are raw float bits. Descriptor Int32 words are read from RAM/sign-extended before output writes. Arithmetic addresses/dimensions checked Int64. Source/destination alias live; no snapshots. Descriptor stricter dispatch route explicitly guards start>=0,start+6<=RAM.count.

### 100 GEMV

Args [r0 yStart,w1 A,w2 x,f3 alpha,f4 beta,r5 descriptor]. Descriptor [xStride,yStride,aLead,transposeFlag,rows,cols]. Flag nonzero true. !transpose: outCount=rows,inCount=cols,A(i,k)=aStart+i+k*aLead. transpose: outCount=cols,inCount=rows,A(i,k)=aStart+k+i*aLead.

For i output, dot64=sum Double(Float32(A(i,k)*x[xStart+k*xStride])). dotFloat=Float32(dot64). y[yStart+i*yStride]=Float32(Float32(alpha*dotFloat)+Float32(beta*oldY)). Separate products/add,noFMA.

Bounds rows/cols>=0,starts>=0; xCount>=xStart+inCount*xStride;RAMcount>=yStart+outCount*yStride;aLead>=rows;Acount>=aStart+cols*aLead (also transpose). Evidence598d0,59eb4..5a0ec,64368.

### 101 GER

Args [r0 aStart,r1 aLead,w2 x,w3 y,f4 alpha,r5 descriptor]. Descriptor first4 [xStride,yStride,rows,cols],but stricter dispatch guards SIX words. Loop j outer:scaledY=Float32(alpha*y[yStart+j*yStride]);i inner:A[aStart+i+j*aLead]=Float32(oldA+Float32(scaledY*x[xStart+i*xStride])). AllFloat32,noDouble/noFMA.

Bounds rows/cols>=0,starts>=0;xCount>=xStart+rows*xStride;yCount>=yStart+cols*yStride;aLead>=rows;RAMcount>=aStart+cols*aLead. Evidence59640..598a8,64a80.

### 102 GEMM

Args [r0 cStart,w1 A,w2 B,f3 alpha,f4 beta,r5 dims,r6 flags]. dims=[cLead,aLead,bLead,rows,cols,inner]; flags first2=[transposeA,transposeB],nonzero true. Stricter dispatch guards SIX words at each descriptor,even flags only consumes2.

C(i,j)=cStart+i+j*cLead. !tA:A(i,k)=aStart+i+k*aLead;tA:aStart+k+i*aLead. !tB:B(k,j)=bStart+k+j*bLead;tB:bStart+j+k*bLead. Loop j outer,i middle,k inner. Float64 sum of Float32-rounded A*B products,narrow dot toFloat32. C=Float32(Float32(alpha*dotFloat)+Float32(beta*oldC)).

Bounds rows/cols/inner>=0,starts>=0;cLead>=rows,Ccount>=cStart+cols*cLead. tA:aLead>=inner,Acount>=aStart+rows*aLead;!tA:aLead>=rows,Acount>=aStart+inner*aLead. tB:bLead>=cols,Bcount>=bStart+inner*bLead;!tB:bLead>=inner,Bcount>=bStart+cols*bLead.

inner0 still readsC and computes alpha*0+beta*oldC;NaN alpha propagates. rows0/cols0 no writes but validation remains. Evidence5a258..5a590,65294.

## 103 transpose

Args [r0 start,r1 rows,r2 cols],RAM. Validate nonnegative dimensions/start,checked product/end,RAMcount>=start+rows*cols. Then asserts RAMcount==rows*cols (65db8..65dc8),effectively forces start0. Assertion native trap,not ordinary range error.

COW snapshot of whole original RAM. For j0..<cols outer,i0..<rows inner:RAM[start+i+j*rows]=snapshot[j+i*cols]. Source omits start (65f68). Thus accepted inputs transpose row-major rows*cols array. Empty dimensions only with emptyRAM,start0. Evidence65cd8..660xx.

## Verification priorities / residual unknowns

Preserve raw/resolved argument choice,coefficient67 order,Float32 rounding and double reductions,descriptor order,n*stride bounds. Test overlap64 versus live67/68/73/matrices versus snapshot75/103,zero strides,repeated indices,empty vectors,ROM boundary,short descriptors,transpose flags,inner0,NaN/inf/signed0,conversion93 outsideInt32 insideInt64. JVM casts alone do not emulate Swift conversion traps. Exact Swift argsort order for NaN keys in merge paths and libm low bits need runtime oracle. Exact run-mode selection/guard distinction remains ABI responsibility.
