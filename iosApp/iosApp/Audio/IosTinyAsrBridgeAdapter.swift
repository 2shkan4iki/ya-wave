import Foundation
import Shared

final class IosTinyAsrBridgeAdapter: NSObject, IosTinyAsrHandler {
    private let runner = YWOnnxTinyAsr()

    var isRuntimeSupported: Bool {
        YWOnnxTinyAsr.isRuntimeSupported()
    }

    func transcribeChunkPacked(
        modelDirPath: String,
        features: KotlinFloatArray,
        numFrames: Int32,
        langId: Int32,
        vocabMask: KotlinBooleanArray,
        blankIdx: Int32,
        eouIdx: Int32,
        contextSize: Int32,
        maxTokensPerStep: Int32
    ) -> KotlinIntArray {
        let featCount = Int(features.size)
        var featBuf = [Float](repeating: 0, count: featCount)
        for i in 0..<featCount {
            featBuf[i] = features.get(index: Int32(i))
        }

        let maskCount = Int(vocabMask.size)
        var maskBuf = [UInt8](repeating: 0, count: maskCount)
        for i in 0..<maskCount {
            maskBuf[i] = vocabMask.get(index: Int32(i)) ? 1 : 0
        }

        let numbers: [NSNumber] = featBuf.withUnsafeBufferPointer { fPtr in
            maskBuf.withUnsafeBufferPointer { mPtr in
                guard let fBase = fPtr.baseAddress, let mBase = mPtr.baseAddress else {
                    return []
                }
                return runner.transcribeChunk(
                    withModelDir: modelDirPath,
                    features: fBase,
                    numFrames: numFrames,
                    langId: langId,
                    vocabMask: mBase,
                    vocabSize: Int32(maskCount),
                    blankIdx: blankIdx,
                    eouIdx: eouIdx,
                    contextSize: contextSize,
                    maxTokensPerStep: maxTokensPerStep
                )
            }
        }

        let result = KotlinIntArray(size: Int32(numbers.count))
        for (idx, num) in numbers.enumerated() {
            result.set(index: Int32(idx), value: num.int32Value)
        }
        return result
    }

    func releaseSessions() {
        runner.releaseSessions()
    }
}
