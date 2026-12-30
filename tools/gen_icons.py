#!/usr/bin/env python3
"""Generates YaWave app icons (rounded icons + 8 accent color variants) for all platforms.

Renders the waveform from assets/branding/yawave-icon.svg using analytical SDF
with supersampling for crisp anti-aliasing, radial background gradient, vertical
linear wave gradient, and soft Gaussian glow.

Usage:
    python3 tools/gen_icons.py
"""

from __future__ import annotations

from dataclasses import dataclass
import io
import json
from pathlib import Path
import struct

import numpy as np
from PIL import Image, ImageFilter


ROOT = Path(__file__).resolve().parent.parent


@dataclass(frozen=True)
class IconVariant:
    id: str
    ios_name: str
    android_suffix: str
    bg_center: str
    bg_mid: str
    bg_edge: str
    wave_top: str
    wave_mid: str
    wave_bottom: str
    snowflakes: bool = False


VARIANTS: tuple[IconVariant, ...] = (
    IconVariant(
        id="default",
        ios_name="AppIcon",
        android_suffix="",
        bg_center="#1A1526",
        bg_mid="#111017",
        bg_edge="#0B0B0F",
        wave_top="#D4B5FF",
        wave_mid="#A875FF",
        wave_bottom="#7C4DFF",
    ),
    IconVariant(
        id="yellow",
        ios_name="AppIconYellow",
        android_suffix="_yellow",
        bg_center="#262012",
        bg_mid="#17140E",
        bg_edge="#0F0D09",
        wave_top="#FFF0A6",
        wave_mid="#FFDB4D",
        wave_bottom="#F5A623",
    ),
    IconVariant(
        id="blue",
        ios_name="AppIconBlue",
        android_suffix="_blue",
        bg_center="#111D2B",
        bg_mid="#0E131B",
        bg_edge="#090C12",
        wave_top="#99D0FF",
        wave_mid="#3BA0FF",
        wave_bottom="#146CE0",
    ),
    IconVariant(
        id="pink",
        ios_name="AppIconPink",
        android_suffix="_pink",
        bg_center="#26121A",
        bg_mid="#170E12",
        bg_edge="#0F090C",
        wave_top="#FF9BB5",
        wave_mid="#F74776",
        wave_bottom="#D4194D",
    ),
    IconVariant(
        id="teal",
        ios_name="AppIconTeal",
        android_suffix="_teal",
        bg_center="#102423",
        bg_mid="#0D1716",
        bg_edge="#090F0F",
        wave_top="#8CF5EB",
        wave_mid="#1DD9C7",
        wave_bottom="#0A9E90",
    ),
    IconVariant(
        id="green",
        ios_name="AppIconGreen",
        android_suffix="_green",
        bg_center="#122417",
        bg_mid="#0E1710",
        bg_edge="#090F0B",
        wave_top="#9BF2AE",
        wave_mid="#3ED464",
        wave_bottom="#1F9D40",
    ),
    IconVariant(
        id="red",
        ios_name="AppIconRed",
        android_suffix="_red",
        bg_center="#261412",
        bg_mid="#170F0E",
        bg_edge="#0F0A09",
        wave_top="#FFA199",
        wave_mid="#F75245",
        wave_bottom="#CF2419",
    ),
    IconVariant(
        id="orange",
        ios_name="AppIconOrange",
        android_suffix="_orange",
        bg_center="#261A10",
        bg_mid="#17120D",
        bg_edge="#0F0C09",
        wave_top="#FFC285",
        wave_mid="#FF881A",
        wave_bottom="#D95C00",
    ),
    IconVariant(
        id="winter",
        ios_name="AppIconWinter",
        android_suffix="_winter",
        bg_center="#0E2238",
        bg_mid="#0A1626",
        bg_edge="#050B14",
        wave_top="#F0FAFF",
        wave_mid="#8CD8FF",
        wave_bottom="#2E86DE",
        snowflakes=True,
    ),
)

# Straight line segments of the SVG waveform in 512x512 coordinates.
WAVE_SEGMENTS: tuple[tuple[float, float, float, float], ...] = (
    (96.0, 256.0, 124.0, 256.0),
    (140.0, 272.0, 140.0, 284.0),
    (172.0, 284.0, 172.0, 208.0),
    (204.0, 208.0, 204.0, 352.0),
    (236.0, 352.0, 236.0, 144.0),
    (268.0, 144.0, 268.0, 318.0),
    (300.0, 318.0, 300.0, 198.0),
    (332.0, 198.0, 332.0, 276.0),
    (364.0, 276.0, 364.0, 272.0),
    (380.0, 256.0, 416.0, 256.0),
)

# Circular arcs (cx, cy, radius, sector_kind) connecting the segments.
WAVE_ARCS: tuple[tuple[float, float, float, str], ...] = (
    (124.0, 272.0, 16.0, "q_tr"),
    (156.0, 284.0, 16.0, "bot"),
    (188.0, 208.0, 16.0, "top"),
    (220.0, 352.0, 16.0, "bot"),
    (252.0, 144.0, 16.0, "top"),
    (284.0, 318.0, 16.0, "bot"),
    (316.0, 198.0, 16.0, "top"),
    (348.0, 276.0, 16.0, "bot"),
    (380.0, 272.0, 16.0, "q_tl"),
)

WAVE_STROKE_RADIUS = 11.0  # stroke-width="22" -> radius 11
WAVE_Y_MIN = 128.0
WAVE_Y_MAX = 368.0
ROUNDED_CORNER_RADIUS_RATIO = 112.0 / 512.0

ANDROID_DENSITIES: dict[str, tuple[int, int]] = {
    "mdpi": (48, 108),
    "hdpi": (72, 162),
    "xhdpi": (96, 216),
    "xxhdpi": (144, 324),
    "xxxhdpi": (192, 432),
}

ICO_SIZES: tuple[int, ...] = (16, 24, 32, 48, 64, 128, 256)

ICNS_CHUNKS: tuple[tuple[bytes, int], ...] = (
    (b"icp4", 16),
    (b"icp5", 32),
    (b"icp6", 64),
    (b"ic07", 128),
    (b"ic08", 256),
    (b"ic09", 512),
    (b"ic10", 1024),
)

_WAVE_MASK_CACHE: dict[tuple[int, float], tuple[np.ndarray, np.ndarray]] = {}
_SHAPE_MASK_CACHE: dict[tuple[int, str], np.ndarray] = {}


def hex_to_rgb(hex_color: str) -> np.ndarray:
    h = hex_color.lstrip("#")
    return np.array([int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)], dtype=np.float32)


def interpolate_3stop(t: np.ndarray, c0: str, c1: str, c2: str, mid: float) -> np.ndarray:
    rgb0 = hex_to_rgb(c0)
    rgb1 = hex_to_rgb(c1)
    rgb2 = hex_to_rgb(c2)
    t = np.clip(t, 0.0, 1.0)[..., None]
    low = rgb0 + (rgb1 - rgb0) * (t / mid)
    high = rgb1 + (rgb2 - rgb1) * ((t - mid) / (1.0 - mid))
    return np.where(t <= mid, low, high)


def compute_wave_alpha_and_t(size: int, content_scale: float) -> tuple[np.ndarray, np.ndarray]:
    """Computes anti-aliased waveform alpha [0..1] and vertical gradient t [0..1] at size x size."""
    key = (size, round(content_scale, 6))
    if key in _WAVE_MASK_CACHE:
        return _WAVE_MASK_CACHE[key]

    ss = 4 if size <= 512 else 2
    hi = size * ss
    coords = (np.arange(hi, dtype=np.float32) + 0.5) / hi
    u, v = np.meshgrid(coords, coords)
    sx = 256.0 + (u - 0.5) * (512.0 / content_scale)
    sy = 256.0 + (v - 0.5) * (512.0 / content_scale)
    px_svg = 512.0 / (hi * content_scale)

    min_dist = np.full((hi, hi), 1e9, dtype=np.float32)

    for x1, y1, x2, y2 in WAVE_SEGMENTS:
        dx = x2 - x1
        dy = y2 - y1
        seg_len_sq = dx * dx + dy * dy
        t = np.clip(((sx - x1) * dx + (sy - y1) * dy) / seg_len_sq, 0.0, 1.0)
        px = x1 + t * dx
        py = y1 + t * dy
        d = np.hypot(sx - px, sy - py)
        min_dist = np.minimum(min_dist, d)

    for cx, cy, radius, sector in WAVE_ARCS:
        dx = sx - cx
        dy = sy - cy
        if sector == "top":
            mask = dy <= 0.0
        elif sector == "bot":
            mask = dy >= 0.0
        elif sector == "q_tr":
            mask = (dx >= 0.0) & (dy <= 0.0)
        elif sector == "q_tl":
            mask = (dx <= 0.0) & (dy <= 0.0)
        else:
            raise ValueError(f"Unknown arc sector: {sector}")
        d_arc = np.where(mask, np.abs(np.hypot(dx, dy) - radius), 1e9)
        min_dist = np.minimum(min_dist, d_arc)

    alpha_hi = np.clip((WAVE_STROKE_RADIUS + 0.5 * px_svg - min_dist) / px_svg, 0.0, 1.0)
    alpha = alpha_hi.reshape(size, ss, size, ss).mean(axis=(1, 3))

    coords_lo = (np.arange(size, dtype=np.float32) + 0.5) / size
    _, v_lo = np.meshgrid(coords_lo, coords_lo)
    sy_lo = 256.0 + (v_lo - 0.5) * (512.0 / content_scale)
    grad_t = np.clip((sy_lo - WAVE_Y_MIN) / (WAVE_Y_MAX - WAVE_Y_MIN), 0.0, 1.0)

    _WAVE_MASK_CACHE[key] = (alpha, grad_t)
    return alpha, grad_t


def compute_shape_mask(size: int, shape: str) -> np.ndarray:
    """Computes an anti-aliased rounded-square or circular mask [0..1] for size x size."""
    key = (size, shape)
    if key in _SHAPE_MASK_CACHE:
        return _SHAPE_MASK_CACHE[key]

    ss = 4 if size <= 512 else 2
    hi = size * ss
    coords = (np.arange(hi, dtype=np.float32) + 0.5) / hi - 0.5
    ux, uy = np.meshgrid(coords, coords)
    px_unit = 1.0 / hi

    if shape == "rounded":
        r = ROUNDED_CORNER_RADIUS_RATIO
        half_inner = 0.5 - r
        qx = np.abs(ux) - half_inner
        qy = np.abs(uy) - half_inner
        sdf = np.hypot(np.maximum(qx, 0.0), np.maximum(qy, 0.0)) + np.minimum(np.maximum(qx, qy), 0.0) - r
    elif shape == "circle":
        sdf = np.hypot(ux, uy) - 0.5
    else:
        raise ValueError(f"Unknown shape: {shape}")

    mask_hi = np.clip(0.5 - sdf / px_unit, 0.0, 1.0)
    mask = mask_hi.reshape(size, ss, size, ss).mean(axis=(1, 3))
    _SHAPE_MASK_CACHE[key] = mask
    return mask


def render_background(size: int, variant: IconVariant) -> Image.Image:
    coords = (np.arange(size, dtype=np.float32) + 0.5) / size - 0.5
    ux, uy = np.meshgrid(coords, coords)
    dist = np.hypot(ux, uy) / 0.6
    rgb = interpolate_3stop(dist, variant.bg_center, variant.bg_mid, variant.bg_edge, mid=0.6)
    rgba = np.empty((size, size, 4), dtype=np.uint8)
    rgba[..., :3] = np.clip(np.round(rgb), 0, 255).astype(np.uint8)
    rgba[..., 3] = 255
    return Image.fromarray(rgba, mode="RGBA")


# Subtle 6-point frost sparkles in 512x512 coordinates for the seasonal Winter icon.
WINTER_SNOWFLAKES: tuple[tuple[float, float, float, float, str], ...] = (
    (142.0, 162.0, 18.0, 0.88, "#EBF8FF"),
    (374.0, 348.0, 15.0, 0.82, "#D2F0FF"),
    (368.0, 152.0, 11.0, 0.78, "#F2FBFF"),
    (148.0, 360.0, 8.0, 0.68, "#C4ECFF"),
)


WINTER_SNOWFLAKES_MONO_COLORS: tuple[str, ...] = (
    "#FFFFFF",
    "#F2F2F7",
    "#FFFFFF",
    "#EBEBF0",
)


def render_snowflakes_layer(
    size: int,
    content_scale: float = 1.0,
    monochrome: bool = False,
) -> Image.Image:
    """Renders crisp anti-aliased 6-point snowflake sparkles for the winter icon."""
    ss = 4 if size <= 512 else 2
    hi = size * ss
    coords = (np.arange(hi, dtype=np.float32) + 0.5) / hi
    u, v = np.meshgrid(coords, coords)
    sx = 256.0 + (u - 0.5) * (512.0 / content_scale)
    sy = 256.0 + (v - 0.5) * (512.0 / content_scale)
    px_svg = 512.0 / (hi * content_scale)

    acc_rgb = np.zeros((size, size, 3), dtype=np.float32)
    acc_a = np.zeros((size, size), dtype=np.float32)

    for idx, (cx, cy, radius, opacity, hex_color) in enumerate(WINTER_SNOWFLAKES):
        if monochrome:
            stroke_r = max(1.9, radius * 0.16)
            flake_opacity = min(1.0, opacity * 1.12)
            flake_color = WINTER_SNOWFLAKES_MONO_COLORS[idx % len(WINTER_SNOWFLAKES_MONO_COLORS)]
        else:
            stroke_r = max(1.6, radius * 0.14)
            flake_opacity = opacity
            flake_color = hex_color
        min_d = np.full((hi, hi), 1e9, dtype=np.float32)
        for angle_idx in range(3):
            angle = np.deg2rad(angle_idx * 60.0)
            dx_a = float(np.cos(angle))
            dy_a = float(np.sin(angle))
            x1, y1 = cx - dx_a * radius, cy - dy_a * radius
            x2, y2 = cx + dx_a * radius, cy + dy_a * radius
            vx, vy = x2 - x1, y2 - y1
            seg_len_sq = vx * vx + vy * vy
            t = np.clip(((sx - x1) * vx + (sy - y1) * vy) / seg_len_sq, 0.0, 1.0)
            d = np.hypot(sx - (x1 + t * vx), sy - (y1 + t * vy))
            min_d = np.minimum(min_d, d)

        a_hi = np.clip((stroke_r + 0.5 * px_svg - min_d) / px_svg, 0.0, 1.0) * flake_opacity
        a = a_hi.reshape(size, ss, size, ss).mean(axis=(1, 3))
        rgb = hex_to_rgb(flake_color)
        inv = 1.0 - acc_a
        acc_rgb += rgb[None, None, :] * (a * inv)[..., None]
        acc_a = acc_a + a * inv

    out = np.zeros((size, size, 4), dtype=np.uint8)
    safe_a = np.where(acc_a > 1e-5, acc_a, 1.0)
    out[..., :3] = np.clip(np.round(acc_rgb / safe_a[..., None]), 0, 255).astype(np.uint8)
    out[..., 3] = np.clip(np.round(acc_a * 255.0), 0, 255).astype(np.uint8)
    out[out[..., 3] == 0, :3] = 0
    return Image.fromarray(out, mode="RGBA")


def render_wave_layer(
    size: int,
    colors: tuple[str, str, str],
    content_scale: float = 1.0,
    with_glow: bool = True,
    snowflakes: bool = False,
    monochrome_snowflakes: bool = False,
) -> Image.Image:
    alpha, grad_t = compute_wave_alpha_and_t(size, content_scale)
    rgb = interpolate_3stop(grad_t, colors[0], colors[1], colors[2], mid=0.5)

    wave_rgba = np.empty((size, size, 4), dtype=np.uint8)
    wave_rgba[..., :3] = np.clip(np.round(rgb), 0, 255).astype(np.uint8)
    wave_rgba[..., 3] = np.clip(np.round(alpha * 255.0), 0, 255).astype(np.uint8)
    wave_img = Image.fromarray(wave_rgba, mode="RGBA")

    if snowflakes:
        flakes = render_snowflakes_layer(
            size,
            content_scale=content_scale,
            monochrome=monochrome_snowflakes,
        )
        wave_img = Image.alpha_composite(wave_img, flakes)

    if not with_glow:
        return wave_img

    sigma = 2.5 * (size / 512.0) * content_scale
    glow_img = wave_img.filter(ImageFilter.GaussianBlur(radius=sigma))
    glow_arr = np.array(glow_img, dtype=np.float32)
    glow_arr[..., 3] = np.round(glow_arr[..., 3] * 0.35)
    dim_glow = Image.fromarray(np.clip(glow_arr, 0, 255).astype(np.uint8), mode="RGBA")
    composed = Image.alpha_composite(dim_glow, wave_img)
    comp_arr = np.array(composed)
    comp_arr[comp_arr[..., 3] == 0, :3] = 0
    return Image.fromarray(comp_arr, mode="RGBA")


def apply_mask(img: Image.Image, shape: str) -> Image.Image:
    arr = np.array(img, dtype=np.float32)
    mask = compute_shape_mask(img.width, shape)
    alpha = np.round(arr[..., 3] * mask).astype(np.uint8)
    out = np.clip(np.round(arr), 0, 255).astype(np.uint8)
    out[..., 3] = alpha
    out[alpha == 0, :3] = 0
    return Image.fromarray(out, mode="RGBA")


def render_icon(
    size: int,
    variant: IconVariant,
    shape: str = "rounded",
    content_scale: float = 1.0,
) -> Image.Image:
    bg = render_background(size, variant)
    wave = render_wave_layer(
        size,
        (variant.wave_top, variant.wave_mid, variant.wave_bottom),
        content_scale=content_scale,
        snowflakes=variant.snowflakes,
    )
    composed = Image.alpha_composite(bg, wave)
    if shape == "square":
        return composed.convert("RGB")
    return apply_mask(composed, shape)


def save_png(img: Image.Image, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    img.save(path, format="PNG", optimize=True)


def save_ico(variant: IconVariant, path: Path) -> None:
    """Writes a multi-resolution PNG-encoded ICO containing 16..256 px RGBA rounded icons."""
    path.parent.mkdir(parents=True, exist_ok=True)
    base_512 = render_icon(512, variant, shape="rounded")
    payloads: list[tuple[int, bytes]] = []
    for sz in ICO_SIZES:
        frame = base_512 if sz == 512 else render_icon(sz, variant, shape="rounded")
        buf = io.BytesIO()
        frame.save(buf, format="PNG", optimize=True)
        payloads.append((sz, buf.getvalue()))

    count = len(payloads)
    header = struct.pack("<HHH", 0, 1, count)
    offset = 6 + 16 * count
    entries = bytearray()
    data = bytearray()
    for sz, png_bytes in payloads:
        dim_byte = 0 if sz >= 256 else sz
        entries += struct.pack(
            "<BBBBHHII",
            dim_byte,
            dim_byte,
            0,
            0,
            1,
            32,
            len(png_bytes),
            offset,
        )
        data += png_bytes
        offset += len(png_bytes)

    path.write_bytes(header + bytes(entries) + bytes(data))


def save_icns(variant: IconVariant, path: Path) -> None:
    """Writes a macOS ICNS with 82% padded rounded-square icons centered on transparent canvas."""
    path.parent.mkdir(parents=True, exist_ok=True)
    master_1024 = render_icon(1024, variant, shape="rounded")
    chunks = bytearray()
    for tag, sz in ICNS_CHUNKS:
        inner_sz = max(12, round(sz * 0.82))
        inner = master_1024.resize((inner_sz, inner_sz), Image.Resampling.LANCZOS)
        canvas = Image.new("RGBA", (sz, sz), (0, 0, 0, 0))
        pad = (sz - inner_sz) // 2
        canvas.paste(inner, (pad, pad), inner)
        buf = io.BytesIO()
        canvas.save(buf, format="PNG", optimize=True)
        png_bytes = buf.getvalue()
        chunks += tag + struct.pack(">I", 8 + len(png_bytes)) + png_bytes

    total_len = 8 + len(chunks)
    path.write_bytes(b"icns" + struct.pack(">I", total_len) + bytes(chunks))


def write_android_bg_xml(variant: IconVariant, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    xml = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    xmlns:aapt="http://schemas.android.com/aapt"\n'
        '    android:width="108dp"\n'
        '    android:height="108dp"\n'
        '    android:viewportWidth="108"\n'
        '    android:viewportHeight="108">\n'
        '    <path android:pathData="M0,0h108v108h-108z">\n'
        '        <aapt:attr name="android:fillColor">\n'
        '            <gradient\n'
        '                android:type="radial"\n'
        '                android:centerX="54"\n'
        '                android:centerY="54"\n'
        '                android:gradientRadius="43.2">\n'
        f'                <item android:offset="0.0" android:color="{variant.bg_center}" />\n'
        f'                <item android:offset="0.6" android:color="{variant.bg_mid}" />\n'
        f'                <item android:offset="1.0" android:color="{variant.bg_edge}" />\n'
        '            </gradient>\n'
        '        </aapt:attr>\n'
        '    </path>\n'
        '</vector>\n'
    )
    path.write_text(xml, encoding="utf-8")


def write_android_adaptive_xml(bg_res: str, fg_res: str, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    xml = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        f'    <background android:drawable="@drawable/{bg_res}" />\n'
        f'    <foreground android:drawable="@mipmap/{fg_res}" />\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n'
        '</adaptive-icon>\n'
    )
    path.write_text(xml, encoding="utf-8")


def write_ios_contents_json(path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    contents = {
        "images": [
            {
                "filename": "app-icon-1024.png",
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
            {
                "appearances": [{"appearance": "luminosity", "value": "dark"}],
                "filename": "app-icon-dark-1024.png",
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
            {
                "appearances": [{"appearance": "luminosity", "value": "tinted"}],
                "filename": "app-icon-tinted-1024.png",
                "idiom": "universal",
                "platform": "ios",
                "size": "1024x1024",
            },
        ],
        "info": {"author": "xcode", "version": 1},
    }
    path.write_text(json.dumps(contents, indent=2) + "\n", encoding="utf-8")


def main() -> None:
    default_variant = VARIANTS[0]

    # 1. Branding & Desktop default assets
    default_512 = render_icon(512, default_variant, shape="rounded")
    save_png(default_512, ROOT / "assets/branding/yawave-icon.png")
    save_png(default_512, ROOT / "desktopApp/src/main/resources/yawave-icon.png")
    save_ico(default_variant, ROOT / "desktopApp/src/main/resources/yawave.ico")
    save_icns(default_variant, ROOT / "desktopApp/src/main/resources/yawave.icns")

    # Shared monochrome tinted iOS wave (reused across all iOS appiconsets)
    ios_tinted_wave = render_wave_layer(1024, ("#FFFFFF", "#F2F2F7", "#E5E5EA"))

    # 2. All 8 color variants across Desktop runtime, Android, and iOS
    android_res = ROOT / "androidApp/src/main/res"
    ios_assets = ROOT / "iosApp/iosApp/Assets.xcassets"
    jvm_icons_dir = ROOT / "shared/src/jvmMain/resources/icons"

    for variant in VARIANTS:
        # Desktop runtime variant icon (512x512 RGBA rounded square)
        rounded_512 = default_512 if variant.id == "default" else render_icon(512, variant, shape="rounded")
        save_png(rounded_512, jvm_icons_dir / f"yawave-icon-{variant.id}.png")

        # Android adaptive background & xml
        if variant.id == "default":
            bg_name = "ic_launcher_background"
            fg_name = "ic_launcher_foreground"
            launcher_base = "ic_launcher"
        else:
            bg_name = f"ic_launcher_bg{variant.android_suffix}"
            fg_name = f"ic_launcher{variant.android_suffix}_foreground"
            launcher_base = f"ic_launcher{variant.android_suffix}"
            write_android_adaptive_xml(
                bg_name,
                fg_name,
                android_res / f"mipmap-anydpi-v26/{launcher_base}.xml",
            )
            write_android_adaptive_xml(
                bg_name,
                fg_name,
                android_res / f"mipmap-anydpi-v26/{launcher_base}_round.xml",
            )

        write_android_bg_xml(variant, android_res / f"drawable/{bg_name}.xml")

        # Android adaptive foreground mipmaps (minSdk = 26 uses mipmap-anydpi-v26 adaptive icons)
        fg_432 = render_wave_layer(
            432,
            (variant.wave_top, variant.wave_mid, variant.wave_bottom),
            content_scale=72.0 / 108.0,
            snowflakes=variant.snowflakes,
        )
        for density, (_icon_px, fg_px) in ANDROID_DENSITIES.items():
            fg_img = fg_432 if fg_px == 432 else fg_432.resize((fg_px, fg_px), Image.Resampling.LANCZOS)
            save_png(fg_img, android_res / f"mipmap-{density}/{fg_name}.png")

        # iOS appiconsets (light opaque RGB, dark transparent RGBA, tinted transparent RGBA)
        iconset_dir = ios_assets / f"{variant.ios_name}.appiconset"
        write_ios_contents_json(iconset_dir / "Contents.json")
        save_png(render_icon(1024, variant, shape="square"), iconset_dir / "app-icon-1024.png")
        save_png(
            render_wave_layer(
                1024,
                (variant.wave_top, variant.wave_mid, variant.wave_bottom),
                snowflakes=variant.snowflakes,
            ),
            iconset_dir / "app-icon-dark-1024.png",
        )
        tinted_wave = (
            render_wave_layer(
                1024,
                ("#FFFFFF", "#F2F2F7", "#E5E5EA"),
                snowflakes=True,
                monochrome_snowflakes=True,
            )
            if variant.snowflakes
            else ios_tinted_wave
        )
        save_png(tinted_wave, iconset_dir / "app-icon-tinted-1024.png")

    print(f"Generated icons for {len(VARIANTS)} variants across branding, Desktop, Android, and iOS.")


if __name__ == "__main__":
    main()
