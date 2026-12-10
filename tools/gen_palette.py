#!/usr/bin/env python3
"""Генерирует shared/src/commonMain/kotlin/com/yawave/app/ui/theme/WavePalette.kt
из JS-чанков официального приложения (app.asar или распакованная папка).

Примеры запуска:
  python3 tools/gen_palette.py --asar app.asar
  python3 tools/gen_palette.py <unpacked>/app/_next/static/chunks
"""

from __future__ import annotations

import argparse
import json
import pathlib
import re
import struct


def read_asar_chunks(asar_path: pathlib.Path) -> list[tuple[str, str]]:
    with asar_path.open("rb") as f:
        _, header_size = struct.unpack("<II", f.read(8))
        _, json_len = struct.unpack("<II", f.read(8))
        header = json.loads(f.read(json_len).decode("utf8"))
        data_offset = 8 + header_size
        results: list[tuple[str, str]] = []

        def walk(node: dict, cur_path: str) -> None:
            files = node.get("files")
            if isinstance(files, dict):
                for name in sorted(files):
                    walk(files[name], f"{cur_path}/{name}" if cur_path else name)
            elif cur_path.startswith("app/_next/static/chunks/") and cur_path.endswith(".js"):
                if "offset" in node and "size" in node:
                    f.seek(data_offset + int(node["offset"]))
                    text = f.read(int(node["size"])).decode("utf8", errors="ignore")
                    results.append((cur_path, text))

        walk(header, "")
        return results


def extract_js_obj(src: str, name: str):
    m = re.search(re.escape(name) + r"=[\[{]", src)
    if not m:
        raise ValueError(f"Symbol {name} not found")
    i = m.end() - 1
    depth, j = 0, i
    while j < len(src):
        c = src[j]
        if c in "{[":
            depth += 1
        elif c in "}]":
            depth -= 1
            if depth == 0:
                break
        j += 1
    text = src[i : j + 1]
    text = re.sub(r"([{,])([a-zA-Z_]+):", r'\1"\2":', text)
    return json.loads(text)


def hex_to_rgb_expr(h: str) -> str:
    h = h.lstrip("#")
    return f"RgbColor(0x{h[0:2].upper()}, 0x{h[2:4].upper()}, 0x{h[4:6].upper()})"


def generate_kotlin(stops: dict[str, list[str]], buckets: list[dict], light: list[dict]) -> str:
    lines: list[str] = [
        "// Сгенерировано tools/gen_palette.py из бандла официального приложения. Руками не править.",
        "",
        "package com.yawave.app.ui.theme",
        "",
        "import androidx.compose.runtime.Immutable",
        "import androidx.compose.ui.graphics.Color",
        "import kotlin.math.abs",
        "import kotlin.math.max",
        "import kotlin.math.min",
        "",
        "@Immutable",
        "data class RgbColor(val r: Int, val g: Int, val b: Int) {",
        "    fun toComposeColor(alpha: Float = 1f): Color = Color(",
        "        red = (r.coerceIn(0, 255)) / 255f,",
        "        green = (g.coerceIn(0, 255)) / 255f,",
        "        blue = (b.coerceIn(0, 255)) / 255f,",
        "        alpha = alpha.coerceIn(0f, 1f),",
        "    )",
        "",
        "    companion object {",
        "        fun fromHex(hex: String?): RgbColor? {",
        "            val clean = hex?.trim()?.removePrefix(\"#\") ?: return null",
        "            if (clean.length != 6) return null",
        "            val r = clean.substring(0, 2).toIntOrNull(16) ?: return null",
        "            val g = clean.substring(2, 4).toIntOrNull(16) ?: return null",
        "            val b = clean.substring(4, 6).toIntOrNull(16) ?: return null",
        "            return RgbColor(r, g, b)",
        "        }",
        "    }",
        "}",
        "",
        "@Immutable",
        "data class ColorBucket(",
        "    val name: String,",
        "    val start: Int,",
        "    val end: Int,",
        "    val primary: RgbColor,",
        "    val stops: List<RgbColor>,",
        ")",
        "",
        "@Immutable",
        "data class LightnessBucket(",
        "    val name: String,",
        "    val start: Int,",
        "    val end: Int,",
        ")",
        "",
        "object WavePalette {",
        "    val BUCKETS: List<ColorBucket> = listOf(",
    ]

    for b in buckets:
        stop_exprs = ", ".join(hex_to_rgb_expr(c) for c in stops[b["name"]])
        lines.append(
            f'        ColorBucket("{b["name"]}", {b["start"]}, {b["end"]}, '
            f'{hex_to_rgb_expr(b["primary"])}, listOf({stop_exprs})),'
        )
    lines.append("    )")
    lines.append("")
    lines.append("    val LIGHTNESS: List<LightnessBucket> = listOf(")
    for b in light:
        lines.append(f'        LightnessBucket("{b["name"]}", {b["start"]}, {b["end"]}),')
    lines.append("    )")
    lines.extend([
        "",
        "    fun rgbToHsl(rgb: RgbColor): Triple<Float, Float, Float> {",
        "        val r = rgb.r.coerceIn(0, 255) / 255f",
        "        val g = rgb.g.coerceIn(0, 255) / 255f",
        "        val b = rgb.b.coerceIn(0, 255) / 255f",
        "        val cMax = max(r, max(g, b))",
        "        val cMin = min(r, min(g, b))",
        "        val d = cMax - cMin",
        "        val l = (cMax + cMin) / 2f",
        "        if (d == 0f) return Triple(0f, 0f, l * 100f)",
        "        val s = d / (1f - abs(2f * l - 1f))",
        "        var h = when (cMax) {",
        "            r -> ((g - b) / d) % 6f",
        "            g -> (b - r) / d + 2f",
        "            else -> (r - g) / d + 4f",
        "        } * 60f",
        "        if (h < 0f) h += 360f",
        "        return Triple(h, s * 100f, l * 100f)",
        "    }",
        "",
        "    fun bucketForColor(rgb: RgbColor?): ColorBucket {",
        '        val fallback = BUCKETS.firstOrNull { it.name == "slate" } ?: BUCKETS.first()',
        "        if (rgb == null) return fallback",
        "        val (hFloat, s, lFloat) = rgbToHsl(rgb)",
        "        val found = if (s > 0f) {",
        "            val h = hFloat.toInt()",
        "            BUCKETS.firstOrNull { b ->",
        "                if (b.start > b.end) h >= b.start || h <= b.end else h in b.start..b.end",
        "            }",
        "        } else {",
        "            val l = lFloat.toInt()",
        "            val last = LIGHTNESS.lastIndex",
        "            LIGHTNESS.withIndex().firstOrNull { (i, b) ->",
        "                if (i == last) l in b.start..b.end else l >= b.start && l < b.end",
        "            }?.let { (_, b) -> BUCKETS.firstOrNull { it.name == b.name } }",
        "        }",
        "        return found ?: fallback",
        "    }",
        "",
        "    fun waveStopsForColor(rgb: RgbColor?): List<Color> =",
        "        bucketForColor(rgb).stops.map { it.toComposeColor() }",
        "",
        "    fun waveStopsForHex(hex: String?): List<Color> =",
        "        waveStopsForColor(RgbColor.fromHex(hex))",
        "}",
        "",
    ])
    return "\n".join(lines)


def main() -> int:
    default_out = (
        pathlib.Path(__file__).resolve().parent.parent
        / "shared/src/commonMain/kotlin/com/yawave/app/ui/theme/WavePalette.kt"
    )
    parser = argparse.ArgumentParser(description="Generate WavePalette.kt from Yandex Music JS chunks / app.asar")
    parser.add_argument("chunks_dir", nargs="?", help="Path to unpacked app/_next/static/chunks directory")
    parser.add_argument("--asar", type=pathlib.Path, help="Path to Electron app.asar archive")
    parser.add_argument("--out", type=pathlib.Path, default=default_out, help="Output Kotlin file path")
    args = parser.parse_args()

    src = None
    if args.asar:
        for _, text in read_asar_chunks(args.asar):
            if "PRIMARY_GRADIENT_STOPS=" in text:
                src = text
                break
    elif args.chunks_dir:
        chunks = pathlib.Path(args.chunks_dir)
        for p in sorted(chunks.glob("*.js")):
            text = p.read_text(encoding="utf8", errors="ignore")
            if "PRIMARY_GRADIENT_STOPS=" in text:
                src = text
                break
    else:
        parser.print_help()
        return 1

    if src is None:
        raise SystemExit("PRIMARY_GRADIENT_STOPS not found in JS chunks")

    stops = extract_js_obj(src, "t.PRIMARY_GRADIENT_STOPS")
    buckets = extract_js_obj(src, "t.COLOR_BUCKETS")
    light = extract_js_obj(src, "t.LIGHTNESS_COLOR_BUCKETS")

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(generate_kotlin(stops, buckets, light), encoding="utf8")
    print(f"ok: {len(buckets)} buckets, {len(light)} lightness buckets -> {args.out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
