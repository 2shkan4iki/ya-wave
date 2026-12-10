#!/usr/bin/env python3
"""Генерирует shared/src/commonMain/kotlin/com/yawave/app/ui/theme/YaWaveTheme.kt
из CSS официального приложения (app.asar / распакованная папка) или из theme.slint.

Примеры запуска:
  python3 tools/gen_theme.py --asar app.asar
  python3 tools/gen_theme.py <unpacked>/app/_next/static/css
  python3 tools/gen_theme.py --from-slint ../FckYMusic/yamusic-rs/ui/theme.slint
"""

from __future__ import annotations

import argparse
import colorsys
import json
import pathlib
import re
import struct
import sys

NAMED = {
    "transparent": (0, 0, 0, 0.0),
    "grey": (128, 128, 128, 1.0),
    "white": (255, 255, 255, 1.0),
    "black": (0, 0, 0, 1.0),
}

ACCENT_OVERRIDES = {
    "controls-color-primary-default-enabled": "accent.primary",
    "controls-color-primary-default-focused-stroke": "accent.primary.copy(alpha = 0.5f)",
    "controls-color-primary-default-hovered": "accent.hover",
    "controls-color-primary-default-pressed": "accent.pressed",
    "controls-color-primary-on-default-enabled": "accent.onPrimary",
    "controls-color-primary-outline-focused-stroke": "accent.primary.copy(alpha = 0.5f)",
    "controls-color-primary-outline-hovered-stroke": "accent.hover",
    "controls-color-primary-outline-selected-stroke": "accent.primary",
    "controls-color-primary-text-hovered": "accent.hover",
    "logo-color-primary-player": "accent.primary",
    "logo-color-primary-text": "accent.primary",
    "logo-color-primary-variant": "accent.primary",
}


def read_asar_files(asar_path: pathlib.Path, prefix: str, suffix: str) -> list[tuple[str, str]]:
    """Читает текстовые файлы из Electron app.asar без внешних зависимостей."""
    with asar_path.open("rb") as f:
        header_pickle_size, header_size = struct.unpack("<II", f.read(8))
        # Chromium Pickle: 4 bytes payload_size, 4 bytes string_len, then JSON string
        payload_size, json_len = struct.unpack("<II", f.read(8))
        raw_json = f.read(json_len)
        header = json.loads(raw_json.decode("utf8"))
        data_offset = 8 + header_size

        results: list[tuple[str, str]] = []

        def walk(node: dict, cur_path: str) -> None:
            files = node.get("files")
            if isinstance(files, dict):
                for name in sorted(files):
                    child = files[name]
                    next_path = f"{cur_path}/{name}" if cur_path else name
                    walk(child, next_path)
            else:
                if cur_path.startswith(prefix) and cur_path.endswith(suffix):
                    if "offset" in node and "size" in node:
                        off = data_offset + int(node["offset"])
                        size = int(node["size"])
                        f.seek(off)
                        content = f.read(size).decode("utf8", errors="ignore")
                        results.append((cur_path, content))

        walk(header, "")
        return results


def parse_color(s: str) -> tuple[int, int, int, float]:
    s = s.strip()
    if s in NAMED:
        return NAMED[s]
    if s.startswith("#"):
        h = s[1:]
        if len(h) in (3, 4):
            h = "".join(c * 2 for c in h)
        r, g, b = int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)
        a = int(h[6:8], 16) / 255.0 if len(h) == 8 else 1.0
        return r, g, b, a
    m = re.fullmatch(r"(rgba?|hsla?)\(([^)]*)\)", s)
    if not m:
        raise ValueError(f"Unsupported color: {s}")
    parts = [p.strip() for p in m.group(2).replace("/", ",").split(",")]
    a = float(parts[3]) if len(parts) > 3 else 1.0
    if m.group(1).startswith("rgb"):
        r, g, b = (round(float(p)) for p in parts[:3])
    else:
        hh = float(parts[0].rstrip("deg")) / 360.0
        ss = float(parts[1].rstrip("%")) / 100.0
        ll = float(parts[2].rstrip("%")) / 100.0
        r, g, b = (round(c * 255) for c in colorsys.hls_to_rgb(hh, ll, ss))
    return r, g, b, a


def compose_color(s: str) -> str:
    r, g, b, a = parse_color(s)
    al = max(0, min(255, round(a * 255)))
    r = max(0, min(255, r))
    g = max(0, min(255, g))
    b = max(0, min(255, b))
    return f"Color(0x{al:02X}{r:02X}{g:02X}{b:02X})"


def split_top(s: str) -> list[str]:
    out, depth, cur = [], 0, ""
    for ch in s:
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        if ch == "," and depth == 0:
            out.append(cur.strip())
            cur = ""
        else:
            cur += ch
    out.append(cur.strip())
    return out


def parse_brush_expr(v: str) -> tuple[bool, str]:
    """Возвращает (is_gradient, kotlin_expr)."""
    v = v.strip()
    m = re.fullmatch(r"@?linear-gradient\((.*)\)", v)
    if not m:
        return False, compose_color(v)
    args = split_top(m.group(1))
    angle = 180.0
    if re.match(r"^-?[\d.]+(deg|turn)$", args[0]):
        a = args.pop(0)
        angle = float(a[:-4]) * 360.0 if a.endswith("turn") else float(a[:-3])
    stops = []
    for i, st in enumerate(args):
        mm = re.match(r"^(.*?\))\s*([\d.]+%)?$|^(\S+)\s*([\d.]+%)?$", st)
        if not mm:
            raise ValueError(f"Unsupported gradient stop: {st}")
        col = mm.group(1) or mm.group(3)
        pos_str = mm.group(2) or mm.group(4)
        pos = float(pos_str[:-1]) / 100.0 if pos_str else i / max(1, len(args) - 1)
        stops.append(f"{pos:g}f to {compose_color(col)}")
    return True, f"angledLinearGradient({angle:g}f, {', '.join(stops)})"


def rem_to_float(v: str) -> float | None:
    v = v.strip()
    if v.endswith("rem"):
        return float(v[:-3]) * 16.0
    if v.endswith("px"):
        return float(v[:-2])
    if v.endswith("%"):
        return None
    raise ValueError(f"Unsupported dimension: {v}")


def kebab_to_camel(name: str) -> str:
    parts = [p for p in re.split(r"[-_]+", name) if p]
    return parts[0] + "".join(p[0].upper() + p[1:] for p in parts[1:])


def fmt_num(val: float) -> str:
    if abs(val - round(val)) < 1e-6:
        return str(int(round(val)))
    return f"{val:g}"


def parse_from_css_texts(css_texts: list[str]) -> tuple[dict[str, tuple[bool, str, str]], dict[str, float], int]:
    css = "".join(css_texts)
    rules = re.findall(r"([^{}]+)\{([^{}]*)\}", css)
    themes: dict[str, dict[str, str]] = {"light": {}, "dark": {}}
    root: dict[str, str] = {}
    for sel, body in rules:
        sel = sel.strip()
        decls = re.findall(r"(--ym-[a-zA-Z0-9_-]+):([^;]+)", body)
        for t in themes:
            if sel.endswith(f".ym-{t}-theme"):
                for k, v in decls:
                    themes[t].setdefault(k, v.strip())
        if sel == ":root":
            for k, v in decls:
                root.setdefault(k, v.strip())

    def resolve(v: str, table: dict[str, str]) -> str:
        for _ in range(5):
            v = re.sub(
                r"var\((--[a-zA-Z0-9_-]+)\)",
                lambda m: table.get(m.group(1), root.get(m.group(1), m.group(0))),
                v,
            )
        return v

    tokens: dict[str, tuple[bool, str, str]] = {}
    for k in sorted(themes["dark"]):
        if "color" not in k or k not in themes["light"]:
            continue
        try:
            is_grad_l, light_expr = parse_brush_expr(resolve(themes["light"][k], themes["light"]))
            is_grad_d, dark_expr = parse_brush_expr(resolve(themes["dark"][k], themes["dark"]))
        except (ValueError, AttributeError):
            continue
        is_grad = is_grad_l or is_grad_d
        if is_grad and not is_grad_l:
            light_expr = f"SolidColor({light_expr})"
        if is_grad and not is_grad_d:
            dark_expr = f"SolidColor({dark_expr})"
        name = k[5:].replace("_", "-")
        tokens[name] = (is_grad, dark_expr, light_expr)

    sizes: dict[str, float] = {}
    for k in sorted(root):
        if re.match(r"--ym-(spacer-size|radius-size|font-size|font-line-height|icon-size)-", k):
            px = rem_to_float(root[k])
            if px is not None:
                sizes[k[5:]] = px

    dur = root.get("--ym-duration-transition", "0.3s").strip()
    dur_ms = int(round(float(dur[:-2]))) if dur.endswith("ms") else int(round(float(dur[:-1]) * 1000))
    return tokens, sizes, dur_ms


def parse_from_slint(slint_path: pathlib.Path) -> tuple[dict[str, tuple[bool, str, str]], dict[str, float], int]:
    tokens: dict[str, tuple[bool, str, str]] = {}
    sizes: dict[str, float] = {}
    dur_ms = 300
    for line in slint_path.read_text(encoding="utf8").splitlines():
        m = re.match(r"^\s*out property <brush> ([a-z0-9-]+): (.*);$", line)
        if m:
            name, expr = m.group(1), m.group(2).strip()
            expr = re.sub(r"^custom-accent \? [^:]+ : \((.*)\)$", r"\1", expr)
            dm = re.match(r"^dark \? (.*) : (.*)$", expr)
            if not dm:
                continue
            is_grad_d, dark_expr = parse_brush_expr(dm.group(1))
            is_grad_l, light_expr = parse_brush_expr(dm.group(2))
            is_grad = is_grad_d or is_grad_l
            if is_grad and not is_grad_d:
                dark_expr = f"SolidColor({dark_expr})"
            if is_grad and not is_grad_l:
                light_expr = f"SolidColor({light_expr})"
            tokens[name] = (is_grad, dark_expr, light_expr)
            continue
        lm = re.match(r"^\s*out property <length> ([a-z0-9-]+): ([\d.]+)px;$", line)
        if lm:
            sizes[lm.group(1)] = float(lm.group(2))
            continue
        tm = re.match(r"^\s*out property <duration> duration-transition: ([\d.]+)ms;$", line)
        if tm:
            dur_ms = int(round(float(tm.group(1))))
    return tokens, sizes, dur_ms


def generate_kotlin(
    tokens: dict[str, tuple[bool, str, str]],
    sizes: dict[str, float],
    dur_ms: int,
) -> str:
    lines: list[str] = [
        "// Сгенерировано tools/gen_theme.py из CSS официального приложения. Руками не править.",
        "",
        "package com.yawave.app.ui.theme",
        "",
        "import androidx.compose.material3.MaterialTheme",
        "import androidx.compose.material3.Typography",
        "import androidx.compose.material3.darkColorScheme",
        "import androidx.compose.material3.lightColorScheme",
        "import androidx.compose.runtime.Composable",
        "import androidx.compose.runtime.CompositionLocalProvider",
        "import androidx.compose.runtime.Immutable",
        "import androidx.compose.runtime.ReadOnlyComposable",
        "import androidx.compose.runtime.staticCompositionLocalOf",
        "import androidx.compose.ui.geometry.Offset",
        "import androidx.compose.ui.geometry.Size",
        "import androidx.compose.ui.graphics.Brush",
        "import androidx.compose.ui.graphics.Color",
        "import androidx.compose.ui.graphics.LinearGradientShader",
        "import androidx.compose.ui.graphics.Shader",
        "import androidx.compose.ui.graphics.ShaderBrush",
        "import androidx.compose.ui.graphics.SolidColor",
        "import androidx.compose.ui.text.font.FontFamily",
        "import androidx.compose.ui.unit.Dp",
        "import androidx.compose.ui.unit.TextUnit",
        "import androidx.compose.ui.unit.dp",
        "import androidx.compose.ui.unit.sp",
        "import kotlin.math.PI",
        "import kotlin.math.abs",
        "import kotlin.math.cos",
        "import kotlin.math.sin",
        "",
        "@Immutable",
        "data class YaWaveAccent(",
        "    val primary: Color = Color(0xFFFFFF00),",
        "    val hover: Color = Color(0xFFDADA0B),",
        "    val pressed: Color = Color(0xFFFFFF80),",
        "    val onPrimary: Color = Color(0xFF000000),",
        ")",
        "",
        "internal fun angledLinearGradient(",
        "    angleDeg: Float,",
        "    vararg colorStops: Pair<Float, Color>,",
        "): Brush = object : ShaderBrush() {",
        "    private val colors = colorStops.map { it.second }",
        "    private val stops = colorStops.map { it.first }",
        "",
        "    override fun createShader(size: Size): Shader {",
        "        val rad = ((angleDeg - 90.0) * PI / 180.0)",
        "        val dx = cos(rad).toFloat()",
        "        val dy = sin(rad).toFloat()",
        "        val halfLen = (abs(size.width * dx) + abs(size.height * dy)) / 2f",
        "        val cx = size.width / 2f",
        "        val cy = size.height / 2f",
        "        return LinearGradientShader(",
        "            from = Offset(cx - dx * halfLen, cy - dy * halfLen),",
        "            to = Offset(cx + dx * halfLen, cy + dy * halfLen),",
        "            colors = colors,",
        "            colorStops = stops,",
        "        )",
        "    }",
        "}",
        "",
        "@Immutable",
        "data class YaWaveColors(",
    ]

    for name in sorted(tokens):
        is_grad, _, _ = tokens[name]
        prop = kebab_to_camel(name)
        kotlin_type = "Brush" if is_grad else "Color"
        lines.append(f"    val {prop}: {kotlin_type},")
    lines.append(")")
    lines.append("")

    lines.append("fun createYaWaveColors(")
    lines.append("    dark: Boolean = true,")
    lines.append("    customAccent: Boolean = false,")
    lines.append("    accent: YaWaveAccent = YaWaveAccent(),")
    lines.append("): YaWaveColors = YaWaveColors(")
    for name in sorted(tokens):
        _, dark_expr, light_expr = tokens[name]
        prop = kebab_to_camel(name)
        base = f"if (dark) {dark_expr} else {light_expr}" if dark_expr != light_expr else dark_expr
        ov = ACCENT_OVERRIDES.get(name)
        expr = f"if (customAccent) {ov} else ({base})" if ov else base
        lines.append(f"    {prop} = {expr},")
    lines.append(")")
    lines.append("")

    # Sizes grouped cleanly into YaWaveSizes + YaWaveTypography
    size_props = [
        (k, v) for k, v in sorted(sizes.items())
        if k.startswith(("spacer-size-", "radius-size-", "icon-size-"))
    ]
    typo_props = [
        (k, v) for k, v in sorted(sizes.items())
        if k.startswith(("font-size-", "font-line-height-"))
    ]

    lines.append("@Immutable")
    lines.append("data class YaWaveSizes(")
    for k, v in size_props:
        lines.append(f"    val {kebab_to_camel(k)}: Dp = {fmt_num(v)}.dp,")
    lines.append(f"    val durationTransitionMs: Int = {dur_ms},")
    lines.append(")")
    lines.append("")

    lines.append("@Immutable")
    lines.append("data class YaWaveTypography(")
    for k, v in typo_props:
        lines.append(f"    val {kebab_to_camel(k)}: TextUnit = {fmt_num(v)}.sp,")
    lines.append("    val bodyFontFamily: FontFamily = FontFamily.Default,")
    lines.append("    val headlineFontFamily: FontFamily = FontFamily.Default,")
    lines.append(")")
    lines.append("")

    lines.extend([
        "@Immutable",
        "data class YaWaveThemeState(",
        "    val dark: Boolean = true,",
        "    val customAccent: Boolean = false,",
        "    val accent: YaWaveAccent = YaWaveAccent(),",
        "    val colors: YaWaveColors = createYaWaveColors(dark = true),",
        "    val sizes: YaWaveSizes = YaWaveSizes(),",
        "    val typography: YaWaveTypography = YaWaveTypography(),",
        ")",
        "",
        "val LocalYaWaveTheme = staticCompositionLocalOf { YaWaveThemeState() }",
        "",
        "object YaWaveTheme {",
        "    val state: YaWaveThemeState",
        "        @Composable",
        "        @ReadOnlyComposable",
        "        get() = LocalYaWaveTheme.current",
        "",
        "    val colors: YaWaveColors",
        "        @Composable",
        "        @ReadOnlyComposable",
        "        get() = LocalYaWaveTheme.current.colors",
        "",
        "    val sizes: YaWaveSizes",
        "        @Composable",
        "        @ReadOnlyComposable",
        "        get() = LocalYaWaveTheme.current.sizes",
        "",
        "    val typography: YaWaveTypography",
        "        @Composable",
        "        @ReadOnlyComposable",
        "        get() = LocalYaWaveTheme.current.typography",
        "",
        "    val isDark: Boolean",
        "        @Composable",
        "        @ReadOnlyComposable",
        "        get() = LocalYaWaveTheme.current.dark",
        "}",
        "",
        "@Composable",
        "fun YaWaveTheme(",
        "    dark: Boolean = true,",
        "    customAccent: Boolean = false,",
        "    accent: YaWaveAccent = YaWaveAccent(),",
        "    bodyFontFamily: FontFamily = FontFamily.Default,",
        "    headlineFontFamily: FontFamily = FontFamily.Default,",
        "    content: @Composable () -> Unit,",
        ") {",
        "    val colors = createYaWaveColors(dark = dark, customAccent = customAccent, accent = accent)",
        "    val typography = YaWaveTypography(",
        "        bodyFontFamily = bodyFontFamily,",
        "        headlineFontFamily = headlineFontFamily,",
        "    )",
        "    val themeState = YaWaveThemeState(",
        "        dark = dark,",
        "        customAccent = customAccent,",
        "        accent = accent,",
        "        colors = colors,",
        "        typography = typography,",
        "    )",
        "    val baseTypo = Typography()",
        "    val materialTypography = Typography(",
        "        displayLarge = baseTypo.displayLarge.copy(fontFamily = headlineFontFamily, lineHeight = TextUnit.Unspecified),",
        "        displayMedium = baseTypo.displayMedium.copy(fontFamily = headlineFontFamily, lineHeight = TextUnit.Unspecified),",
        "        displaySmall = baseTypo.displaySmall.copy(fontFamily = headlineFontFamily, lineHeight = TextUnit.Unspecified),",
        "        headlineLarge = baseTypo.headlineLarge.copy(fontFamily = headlineFontFamily, lineHeight = TextUnit.Unspecified),",
        "        headlineMedium = baseTypo.headlineMedium.copy(fontFamily = headlineFontFamily, lineHeight = TextUnit.Unspecified),",
        "        headlineSmall = baseTypo.headlineSmall.copy(fontFamily = headlineFontFamily, lineHeight = TextUnit.Unspecified),",
        "        titleLarge = baseTypo.titleLarge.copy(fontFamily = bodyFontFamily, lineHeight = TextUnit.Unspecified),",
        "        titleMedium = baseTypo.titleMedium.copy(fontFamily = bodyFontFamily, lineHeight = TextUnit.Unspecified),",
        "        titleSmall = baseTypo.titleSmall.copy(fontFamily = bodyFontFamily, lineHeight = TextUnit.Unspecified),",
        "        bodyLarge = baseTypo.bodyLarge.copy(fontFamily = bodyFontFamily, lineHeight = TextUnit.Unspecified),",
        "        bodyMedium = baseTypo.bodyMedium.copy(fontFamily = bodyFontFamily, lineHeight = TextUnit.Unspecified),",
        "        bodySmall = baseTypo.bodySmall.copy(fontFamily = bodyFontFamily, lineHeight = TextUnit.Unspecified),",
        "        labelLarge = baseTypo.labelLarge.copy(fontFamily = bodyFontFamily, lineHeight = TextUnit.Unspecified),",
        "        labelMedium = baseTypo.labelMedium.copy(fontFamily = bodyFontFamily, lineHeight = TextUnit.Unspecified),",
        "        labelSmall = baseTypo.labelSmall.copy(fontFamily = bodyFontFamily, lineHeight = TextUnit.Unspecified),",
        "    )",
        "    val materialScheme = if (dark) {",
        "        darkColorScheme(",
        "            primary = colors.controlsColorPrimaryDefaultEnabled,",
        "            onPrimary = colors.controlsColorPrimaryOnDefaultEnabled,",
        "            background = colors.backgroundColorPrimaryEnabledBasic,",
        "            onBackground = colors.controlsColorPrimaryTextEnabledVariant,",
        "            surface = colors.backgroundColorPrimaryEnabledContent,",
        "            onSurface = colors.controlsColorPrimaryTextEnabledVariant,",
        "            surfaceVariant = colors.backgroundColorPrimaryEnabledPopover,",
        "            onSurfaceVariant = colors.controlsColorPrimaryTextEnabled,",
        "            error = colors.messageColorErrorTextEnabled,",
        "        )",
        "    } else {",
        "        lightColorScheme(",
        "            primary = colors.controlsColorPrimaryDefaultEnabled,",
        "            onPrimary = colors.controlsColorPrimaryOnDefaultEnabled,",
        "            background = colors.backgroundColorPrimaryEnabledBasic,",
        "            onBackground = colors.controlsColorPrimaryTextEnabledVariant,",
        "            surface = colors.backgroundColorPrimaryEnabledContent,",
        "            onSurface = colors.controlsColorPrimaryTextEnabledVariant,",
        "            surfaceVariant = colors.backgroundColorPrimaryEnabledPopover,",
        "            onSurfaceVariant = colors.controlsColorPrimaryTextEnabled,",
        "            error = colors.messageColorErrorTextEnabled,",
        "        )",
        "    }",
        "    CompositionLocalProvider(LocalYaWaveTheme provides themeState) {",
        "        MaterialTheme(",
        "            colorScheme = materialScheme,",
        "            typography = materialTypography,",
        "            content = content,",
        "        )",
        "    }",
        "}",
        "",
    ])
    return "\n".join(lines)


def main() -> int:
    default_out = (
        pathlib.Path(__file__).resolve().parent.parent
        / "shared/src/commonMain/kotlin/com/yawave/app/ui/theme/YaWaveTheme.kt"
    )
    parser = argparse.ArgumentParser(description="Generate YaWaveTheme.kt from Yandex Music CSS / app.asar / theme.slint")
    parser.add_argument("css_dir", nargs="?", help="Path to unpacked app/_next/static/css directory")
    parser.add_argument("--asar", type=pathlib.Path, help="Path to Electron app.asar archive")
    parser.add_argument("--from-slint", type=pathlib.Path, help="Path to yamusic-rs ui/theme.slint")
    parser.add_argument("--out", type=pathlib.Path, default=default_out, help="Output Kotlin file path")
    args = parser.parse_args()

    if args.from_slint:
        tokens, sizes, dur_ms = parse_from_slint(args.from_slint)
    elif args.asar:
        files = read_asar_files(args.asar, "app/_next/static/css/", ".css")
        if not files:
            raise SystemExit(f"No CSS files found in {args.asar}")
        tokens, sizes, dur_ms = parse_from_css_texts([txt for _, txt in files])
    elif args.css_dir:
        css_dir = pathlib.Path(args.css_dir)
        css_files = sorted(css_dir.glob("*.css"))
        if not css_files:
            raise SystemExit(f"No *.css files found in {css_dir}")
        tokens, sizes, dur_ms = parse_from_css_texts([p.read_text(encoding="utf8") for p in css_files])
    else:
        parser.print_help()
        return 1

    args.out.parent.mkdir(parents=True, exist_ok=True)
    kotlin_src = generate_kotlin(tokens, sizes, dur_ms)
    args.out.write_text(kotlin_src, encoding="utf8")
    print(f"ok: {len(tokens)} color/brush tokens, {len(sizes)} size/typo tokens, transition={dur_ms}ms -> {args.out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
