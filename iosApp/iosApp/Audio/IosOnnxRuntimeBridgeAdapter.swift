import Foundation
import Shared

final class IosOnnxRuntimeBridgeAdapter: NSObject, IosOnnxRuntimeHandler {
    private let runtime = YWOnnxRuntime()

    var isRuntimeSupported: Bool {
        YWOnnxRuntime.isRuntimeSupported()
    }

    func loadSession(sessionId: String, modelPath: String, intraOpThreads: Int32) -> Bool {
        runtime.loadSession(withId: sessionId, modelPath: modelPath, intraOpThreads: intraOpThreads)
    }

    func runSession(
        sessionId: String,
        inputs: [IosOnnxTensor],
        outputNames: [String]
    ) -> [IosOnnxTensor]? {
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

            switch input.typeCode {
            case 0:
                if let fArr = input.floatData {
                    let n = Int(fArr.size)
                    var buf = [Float](repeating: 0, count: n)
                    for i in 0..<n { buf[i] = fArr.get(index: Int32(i)) }
                    p.rawData = buf.withUnsafeBytes { Data($0) }
                } else {
                    p.rawData = Data()
                }
            case 1:
                if let lArr = input.int64Data {
                    let n = Int(lArr.size)
                    var buf = [Int64](repeating: 0, count: n)
                    for i in 0..<n { buf[i] = lArr.get(index: Int32(i)) }
                    p.rawData = buf.withUnsafeBytes { Data($0) }
                } else {
                    p.rawData = Data()
                }
            case 2:
                if let bArr = input.boolData {
                    let n = Int(bArr.size)
                    var buf = [UInt8](repeating: 0, count: n)
                    for i in 0..<n { buf[i] = bArr.get(index: Int32(i)) ? 1 : 0 }
                    p.rawData = Data(buf)
                } else {
                    p.rawData = Data()
                }
            default:
                p.rawData = Data()
            }
            payloads.append(p)
        }

        guard let outputs = runtime.runSession(withId: sessionId, inputs: payloads, outputNames: outputNames) else {
            return nil
        }

        var result: [IosOnnxTensor] = []
        result.reserveCapacity(outputs.count)
        for out in outputs {
            let ktShape = KotlinLongArray(size: Int32(out.shape.count))
            for (idx, num) in out.shape.enumerated() {
                ktShape.set(index: Int32(idx), value: num.int64Value)
            }
            switch out.typeCode {
            case 0:
                let count = out.rawData.count / MemoryLayout<Float>.size
                let arr = KotlinFloatArray(size: Int32(count))
                out.rawData.withUnsafeBytes { raw in
                    let ptr = raw.bindMemory(to: Float.self)
                    for i in 0..<count { arr.set(index: Int32(i), value: ptr[i]) }
                }
                result.append(IosOnnxTensor(name: out.name, typeCode: 0, shape: ktShape, floatData: arr, int64Data: nil, boolData: nil))
            case 1:
                let count = out.rawData.count / MemoryLayout<Int64>.size
                let arr = KotlinLongArray(size: Int32(count))
                out.rawData.withUnsafeBytes { raw in
                    let ptr = raw.bindMemory(to: Int64.self)
                    for i in 0..<count { arr.set(index: Int32(i), value: ptr[i]) }
                }
                result.append(IosOnnxTensor(name: out.name, typeCode: 1, shape: ktShape, floatData: nil, int64Data: arr, boolData: nil))
            case 2:
                let count = out.rawData.count
                let arr = KotlinBooleanArray(size: Int32(count))
                out.rawData.withUnsafeBytes { raw in
                    let ptr = raw.bindMemory(to: UInt8.self)
                    for i in 0..<count { arr.set(index: Int32(i), value: ptr[i] != 0) }
                }
                result.append(IosOnnxTensor(name: out.name, typeCode: 2, shape: ktShape, floatData: nil, int64Data: nil, boolData: arr))
            default:
                break
            }
        }
        return result
    }

    func releaseSession(sessionId: String) {
        runtime.releaseSession(withId: sessionId)
    }

    func releaseAllSessions() {
        runtime.releaseAllSessions()
    }
}
