import Foundation
import Shared

final class IosTinyAsrBridgeAdapter: NSObject, IosTinyAsrHandler {
    private let runner = YWOnnxTinyAsr()

    var isRuntimeSupported: Bool {
        YWOnnxTinyAsr.isRuntimeSupported()
    }

    func encodeChunk(
        modelDirPath: String,
        features: KotlinFloatArray,
        numFrames: Int32,
        langId: Int32
    ) -> IosEncodedChunk? {
        autoreleasepool {
            let featCount = Int(features.size)
            var featBuf = [Float](repeating: 0, count: featCount)
            for i in 0..<featCount {
                featBuf[i] = features.get(index: Int32(i))
            }
            guard let encoded = featBuf.withUnsafeBufferPointer({ fPtr -> YWOnnxEncodedChunk? in
                guard let base = fPtr.baseAddress else { return nil }
                return runner.encodeChunk(withModelDir: modelDirPath, features: base, numFrames: numFrames, langId: langId)
            }) else {
                return nil
            }

            let floatCount = encoded.floatData.count / MemoryLayout<Float>.size
            let ktArr = KotlinFloatArray(size: Int32(floatCount))
            encoded.floatData.withUnsafeBytes { rawBuf in
                let floats = rawBuf.bindMemory(to: Float.self)
                for i in 0..<floatCount {
                    ktArr.set(index: Int32(i), value: floats[i])
                }
            }
            return IosEncodedChunk(data: ktArr, numFrames: encoded.numFrames, dim: encoded.dim)
        }
    }

    func decodeContinuousPacked(
        modelDirPath: String,
        encoderOutFlat: KotlinFloatArray,
        totalFrames: Int32,
        encDim: Int32,
        vocabMask: KotlinBooleanArray,
        blankIdx: Int32,
        eouIdx: Int32,
        contextSize: Int32,
        maxTokensPerStep: Int32,
        blankBias: Float
    ) -> KotlinIntArray {
        autoreleasepool {
            let encCount = Int(encoderOutFlat.size)
            var encBuf = [Float](repeating: 0, count: encCount)
            for i in 0..<encCount {
                encBuf[i] = encoderOutFlat.get(index: Int32(i))
            }

            let maskCount = Int(vocabMask.size)
            var maskBuf = [UInt8](repeating: 0, count: maskCount)
            for i in 0..<maskCount {
                maskBuf[i] = vocabMask.get(index: Int32(i)) ? 1 : 0
            }

            let numbers: [NSNumber] = encBuf.withUnsafeBufferPointer { ePtr in
                maskBuf.withUnsafeBufferPointer { mPtr in
                    guard let eBase = ePtr.baseAddress, let mBase = mPtr.baseAddress else {
                        return []
                    }
                    return runner.decodeContinuous(
                        withModelDir: modelDirPath,
                        encoderOutFlat: eBase,
                        totalFrames: totalFrames,
                        encDim: encDim,
                        vocabMask: mBase,
                        vocabSize: Int32(maskCount),
                        blankIdx: blankIdx,
                        eouIdx: eouIdx,
                        contextSize: contextSize,
                        maxTokensPerStep: maxTokensPerStep,
                        blankBias: blankBias
                    )
                }
            }

            let result = KotlinIntArray(size: Int32(numbers.count))
            for (idx, num) in numbers.enumerated() {
                result.set(index: Int32(idx), value: num.int32Value)
            }
            return result
        }
    }

    func releaseSessions() {
        autoreleasepool {
            runner.releaseSessions()
        }
    }
}
