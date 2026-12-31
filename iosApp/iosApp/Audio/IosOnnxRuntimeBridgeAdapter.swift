import Foundation
import Shared

final class IosOnnxRuntimeBridgeAdapter: NSObject, IosOnnxRuntimeHandler {
    private let runtime = YWOnnxRuntime()

    var isRuntimeSupported: Bool {
        YWOnnxRuntime.isRuntimeSupported()
    }

    func loadSession(sessionId: String, modelPath: String, intraOpThreads: Int32) -> Bool {
        autoreleasepool {
            runtime.loadSession(withId: sessionId, modelPath: modelPath, intraOpThreads: intraOpThreads)
        }
    }

    func runSession(
        sessionId: String,
        inputs: [IosOnnxTensor],
        outputNames: [String]
    ) -> [IosOnnxTensor]? {
        autoreleasepool {
            var payloads: [YWOnnxTensorPayload] = []
            payloads.reserveCapacity(inputs.count)

            for input in inputs {
                let p = YWOnnxTensorPayload()
                p.name = input.name
                p.typeCode = input.typeCode

                let dimCount = Int(input.shape.size)
                var shapeNums: [NSNumber] = []
                shapeNums.reserveCapacity(dimCount)
                for i in 0..<dimCount {
                    shapeNums.append(NSNumber(value: input.shape.get(index: Int32(i))))
                }
                p.shape = shapeNums
                p.rawData = input.rawData
                payloads.append(p)
            }

            guard let outputs = runtime.runSession(withId: sessionId, inputs: payloads, outputNames: outputNames) else {
                return nil
            }

            var result: [IosOnnxTensor] = []
            result.reserveCapacity(outputs.count)
            for out in outputs {
                guard out.typeCode == 0 || out.typeCode == 1 || out.typeCode == 2 else { continue }
                let ktShape = KotlinLongArray(size: Int32(out.shape.count))
                for (idx, num) in out.shape.enumerated() {
                    ktShape.set(index: Int32(idx), value: num.int64Value)
                }
                result.append(
                    IosOnnxTensor(
                        name: out.name,
                        typeCode: out.typeCode,
                        shape: ktShape,
                        rawData: out.rawData
                    )
                )
            }
            return result
        }
    }

    func releaseSession(sessionId: String) {
        autoreleasepool {
            runtime.releaseSession(withId: sessionId)
        }
    }

    func releaseAllSessions() {
        autoreleasepool {
            runtime.releaseAllSessions()
        }
    }
}
