#!/usr/bin/env bash
set -euo pipefail

# Fetches the official prebuilt ONNX Runtime iOS XCFramework and C headers
# from Microsoft's NuGet package into third_party/onnxruntime/ios/.
# Used by Xcode pre-build phase and GitHub Actions iOS release workflow.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

ORT_VERSION="${YAWAVE_ORT_VERSION:-1.32.0}"
OUT_DIR="${YAWAVE_ORT_IOS_OUT:-${REPO_ROOT}/third_party/onnxruntime/ios}"
MARKER_FILE="${OUT_DIR}/.ort-ios-version"
NUPKG_URL="https://api.nuget.org/v3-flatcontainer/microsoft.ml.onnxruntime/${ORT_VERSION}/microsoft.ml.onnxruntime.${ORT_VERSION}.nupkg"

if [[ -f "${MARKER_FILE}" && "$(cat "${MARKER_FILE}")" == "${ORT_VERSION}" && -d "${OUT_DIR}/iphoneos-arm64/onnxruntime.framework" && -f "${OUT_DIR}/include/onnxruntime_c_api.h" ]]; then
    echo "ONNX Runtime iOS ${ORT_VERSION} already present at ${OUT_DIR}"
    exit 0
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "${TMP_DIR}"' EXIT

echo "Downloading Microsoft.ML.OnnxRuntime ${ORT_VERSION} (iOS XCFramework)..."
curl -fsSL --retry 3 -o "${TMP_DIR}/ort.nupkg" "${NUPKG_URL}"

echo "Extracting iOS XCFramework and headers..."
unzip -q "${TMP_DIR}/ort.nupkg" "runtimes/ios/*" "build/native/include/*" "buildTransitive/*" -d "${TMP_DIR}/extract" 2>/dev/null || \
    unzip -q "${TMP_DIR}/ort.nupkg" -d "${TMP_DIR}/extract"

XCFW_ZIP="$(find "${TMP_DIR}/extract" -maxdepth 6 -type f -name "onnxruntime.xcframework.zip" | head -n1)"
if [[ -n "${XCFW_ZIP}" ]]; then
    unzip -q "${XCFW_ZIP}" -d "${TMP_DIR}/extract/xcfw"
fi

XCFW="$(find "${TMP_DIR}/extract" -maxdepth 6 -type d -name "onnxruntime.xcframework" | head -n1)"
if [[ -z "${XCFW}" ]]; then
    echo "Error: onnxruntime.xcframework not found inside Microsoft.ML.OnnxRuntime ${ORT_VERSION} nupkg" >&2
    exit 1
fi

if [[ -f "${TMP_DIR}/extract/build/native/include/onnxruntime_c_api.h" ]]; then
    HEADER_DIR="${TMP_DIR}/extract/build/native/include"
else
    HEADER_FILE="$(find "${TMP_DIR}/extract" -name "onnxruntime_c_api.h" | head -n1)"
    if [[ -z "${HEADER_FILE}" ]]; then
        echo "Error: onnxruntime_c_api.h not found inside Microsoft.ML.OnnxRuntime ${ORT_VERSION} nupkg" >&2
        exit 1
    fi
    HEADER_DIR="$(dirname "${HEADER_FILE}")"
fi

rm -rf "${OUT_DIR}"
mkdir -p "${OUT_DIR}/include" "${OUT_DIR}/iphoneos-arm64" "${OUT_DIR}/iphonesimulator-arm64"
cp -R "${XCFW}" "${OUT_DIR}/onnxruntime.xcframework"
cp -R "${HEADER_DIR}/." "${OUT_DIR}/include/"

IOS_DEV_FW="$(find "${OUT_DIR}/onnxruntime.xcframework" -maxdepth 2 -type d -name "onnxruntime.framework" -path "*ios-arm64/*" ! -path "*simulator*" ! -path "*maccatalyst*" | head -n1)"
IOS_SIM_FW="$(find "${OUT_DIR}/onnxruntime.xcframework" -maxdepth 2 -type d -name "onnxruntime.framework" -path "*simulator*" | head -n1)"
if [[ -z "${IOS_DEV_FW}" ]]; then
    echo "Error: ios-arm64 onnxruntime.framework not found inside onnxruntime.xcframework" >&2
    exit 1
fi
cp -R "${IOS_DEV_FW}" "${OUT_DIR}/iphoneos-arm64/onnxruntime.framework"
if [[ -n "${IOS_SIM_FW}" ]]; then
    cp -R "${IOS_SIM_FW}" "${OUT_DIR}/iphonesimulator-arm64/onnxruntime.framework"
fi
printf '%s\n' "${ORT_VERSION}" > "${MARKER_FILE}"

echo "Installed ONNX Runtime iOS ${ORT_VERSION} into ${OUT_DIR}"
