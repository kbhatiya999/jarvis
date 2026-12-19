#!/usr/bin/env python3
"""Saves full-resolution cropped screenshots, builds readable area sheets and an overview collage,
and regenerates docs/ui-design/live/README.md newest-first."""

from __future__ import annotations

import argparse
import io
import math
import re
from dataclasses import dataclass
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

PNG_MAGIC = b"\x89PNG\r\n\x1a\n"

# Canonical area groups: (group_key, display_title, filename_slug)
GROUP_SPECS: list[tuple[str, str, str]] = [
    ("today", "Today / Calendar", "today-calendar"),
    ("engage", "Engage", "engage"),
    ("clarify", "Clarify / In-Tray", "clarify-intray"),
    ("reflect", "Reflect", "reflect"),
    ("para", "PARA", "para"),
    ("jarvis", "Jarvis / Search", "jarvis-search"),
    ("settings", "Settings", "settings"),
    ("custom", "Custom", "custom"),
]

SHEET_TITLE_BY_SLUG = {slug: title for _, title, slug in GROUP_SPECS}
MAX_PER_SHEET = 8  # 92/3.23 four phones across, two down, at 600 px: the same size on screen as three across at 700


@dataclass(frozen=True)
class ScreenEntry:
    order: int
    shot_path: Path
    route: str
    label: str
    group: str
    slug: str
    image: Image.Image


def slugify(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-") or "screen"


def load_font(size: int, bold: bool = False) -> ImageFont.ImageFont | ImageFont.FreeTypeFont:
    candidates = (
        [
            "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
            "/System/Library/Fonts/SFNS.ttf",
            "/System/Library/Fonts/Helvetica.ttc",
        ]
        if bold
        else [
            "/System/Library/Fonts/Supplemental/Arial.ttf",
            "/System/Library/Fonts/SFNS.ttf",
            "/System/Library/Fonts/Helvetica.ttc",
        ]
    )
    for path in candidates:
        if Path(path).exists():
            try:
                return ImageFont.truetype(path, size=size)
            except OSError:
                continue
    try:
        return ImageFont.load_default(size=size)
    except TypeError:
        return ImageFont.load_default()


def open_clean_png(path: Path) -> Image.Image:
    raw = path.read_bytes()
    idx = raw.find(PNG_MAGIC)
    if idx < 0:
        raise ValueError(f"Not a valid PNG (missing PNG signature): {path}")
    if idx > 0:
        raw = raw[idx:]
    return Image.open(io.BytesIO(raw)).convert("RGB")


def crop_status_bar(img: Image.Image, crop_top: int) -> Image.Image:
    if crop_top > 0:
        top = min(crop_top, int(img.height * 0.15))
    else:
        top = round(img.height * 0.055)
    if top <= 0 or top >= img.height:
        return img
    return img.crop((0, top, img.width, img.height))


def truncate_text(draw: ImageDraw.ImageDraw, text: str, font: ImageFont.ImageFont, max_width: int) -> str:
    if max_width <= 0:
        return ""
    if draw.textlength(text, font=font) <= max_width:
        return text
    ell = "…"
    lo, hi = 0, len(text)
    while lo < hi:
        mid = (lo + hi + 1) // 2
        if draw.textlength(text[:mid] + ell, font=font) <= max_width:
            lo = mid
        else:
            hi = mid - 1
    return text[:lo] + ell


def load_entries(manifest_path: Path, crop_top: int) -> list[ScreenEntry]:
    entries: list[ScreenEntry] = []
    for line in manifest_path.read_text(encoding="utf-8").splitlines():
        if not line.strip():
            continue
        parts = line.split("\t")
        if len(parts) >= 5:
            shot_path, route, label, group, slug = parts[:5]
        elif len(parts) == 3:
            shot_path, route, label = parts
            group, slug = "custom", slugify(route)
        else:
            raise ValueError(f"Unexpected manifest row: {line!r}")
        img = crop_status_bar(open_clean_png(Path(shot_path)), crop_top)
        entries.append(
            ScreenEntry(
                order=len(entries) + 1,
                shot_path=Path(shot_path),
                route=route,
                label=label,
                group=group,
                slug=slug,
                image=img,
            )
        )
    if not entries:
        raise ValueError("No screenshots listed in manifest.")
    return entries


def save_full_res_screens(entries: list[ScreenEntry], out_folder: Path) -> None:
    out_folder.mkdir(parents=True, exist_ok=True)
    width = 3 if len(entries) >= 100 else 2
    for entry in entries:
        filename = f"{entry.order:0{width}d}-{entry.slug}.png"
        entry.image.save(out_folder / filename, format="PNG", compress_level=6)


def render_grid(
    entries: list[ScreenEntry],
    out_png: Path,
    title: str,
    meta: str,
    *,
    thumb_w: int,
    cols: int,
    card_pad: int,
    label_h: int,
    route_offset: int,
    gap: int,
    margin: int,
    header_h: int,
    h1_size: int,
    meta_size: int,
    label_size: int,
    route_size: int,
    show_order_badge: bool,
) -> None:
    n = len(entries)
    cols = max(1, min(cols, n))
    rows = math.ceil(n / cols)

    thumbs: list[tuple[Image.Image, ScreenEntry]] = []
    for entry in entries:
        scale = thumb_w / entry.image.width
        thumb_h = max(1, round(entry.image.height * scale))
        resized = entry.image.resize((thumb_w, thumb_h), Image.Resampling.LANCZOS)
        thumbs.append((resized, entry))

    row_heights: list[int] = []
    for r in range(rows):
        row_items = thumbs[r * cols : (r + 1) * cols]
        row_heights.append(max(im.height for im, _ in row_items))

    cell_w = thumb_w + card_pad * 2
    canvas_w = margin * 2 + cols * cell_w + (cols - 1) * gap
    grid_h = sum(rh + label_h + card_pad * 2 for rh in row_heights) + (rows - 1) * gap
    canvas_h = margin + header_h + grid_h + margin

    bg = (11, 13, 19)
    card_bg = (20, 23, 32)
    card_border = (42, 47, 64)
    fg = (244, 242, 236)
    muted = (158, 163, 181)
    accent = (95, 212, 255)

    canvas = Image.new("RGB", (canvas_w, canvas_h), bg)
    draw = ImageDraw.Draw(canvas)

    font_h1 = load_font(h1_size, bold=True)
    font_meta = load_font(meta_size, bold=False)
    font_label = load_font(label_size, bold=True)
    font_route = load_font(route_size, bold=False)

    draw.text((margin, margin), title, fill=fg, font=font_h1)
    draw.text((margin, margin + h1_size + 12), meta, fill=muted, font=font_meta)
    draw.line([(margin, margin + header_h - 24), (canvas_w - margin, margin + header_h - 24)], fill=card_border, width=2)

    y = margin + header_h
    for r in range(rows):
        rh = row_heights[r]
        cell_h = rh + label_h + card_pad * 2
        for c in range(cols):
            idx = r * cols + c
            if idx >= n:
                break
            im, entry = thumbs[idx]
            x = margin + c * (cell_w + gap)
            draw.rounded_rectangle(
                [(x, y), (x + cell_w - 1, y + cell_h - 1)],
                radius=16 if thumb_w >= 600 else 14,
                fill=card_bg,
                outline=card_border,
                width=1,
            )
            label_max_w = thumb_w
            if show_order_badge:
                badge = f"#{entry.order:02d}"
                badge_w = draw.textlength(badge, font=font_route)
                draw.text((x + card_pad + thumb_w - badge_w, y + card_pad + 3), badge, fill=muted, font=font_route)
                label_max_w = max(40, int(thumb_w - badge_w - 12))
            label_text = truncate_text(draw, entry.label, font_label, label_max_w)
            route_text = truncate_text(draw, entry.route, font_route, thumb_w)
            draw.text((x + card_pad, y + card_pad), label_text, fill=fg, font=font_label)
            draw.text((x + card_pad, y + card_pad + route_offset), route_text, fill=accent, font=font_route)
            canvas.paste(im, (x + card_pad, y + card_pad + label_h))
        y += cell_h + gap

    out_png.parent.mkdir(parents=True, exist_ok=True)
    canvas.save(out_png, format="PNG", optimize=True)


def build_overview_collage(
    entries: list[ScreenEntry],
    out_png: Path,
    date_label: str,
    commit_label: str,
    device_label: str,
) -> None:
    n = len(entries)
    cols = min(n, 8 if n > 42 else 7 if n > 20 else 5 if n > 9 else 3)
    meta = f"Date: {date_label}   ·   Commit: {commit_label}   ·   Device: {device_label}   ·   {n} screens"
    render_grid(
        entries,
        out_png,
        "Jarvis · Live Design",
        meta,
        thumb_w=340,
        cols=cols,
        card_pad=12,
        label_h=54,
        route_offset=24,
        gap=20,
        margin=36,
        header_h=116,
        h1_size=36,
        meta_size=20,
        label_size=18,
        route_size=13,
        show_order_badge=False,
    )


def build_readable_sheets(
    entries: list[ScreenEntry],
    out_folder: Path,
    date_label: str,
    commit_label: str,
    device_label: str,
) -> None:
    by_group: dict[str, list[ScreenEntry]] = {}
    for entry in entries:
        by_group.setdefault(entry.group, []).append(entry)

    known_keys = {key for key, _, _ in GROUP_SPECS}
    ordered_groups = list(GROUP_SPECS)
    for extra_key in by_group:
        if extra_key not in known_keys:
            ordered_groups.append((extra_key, extra_key.title(), slugify(extra_key)))

    # 92/3.23 pack whole groups in order, up to MAX_PER_SHEET screens a sheet (four across, two down); a group bigger than a
    # sheet is split evenly; no group is ever split to fill a sheet
    sheets: list[tuple[list[ScreenEntry], list[tuple[str, str]]]] = []
    for group_key, group_title, group_slug in ordered_groups:
        group_entries = by_group.get(group_key)
        if not group_entries:
            continue
        parts = math.ceil(len(group_entries) / MAX_PER_SHEET)
        per = math.ceil(len(group_entries) / parts)
        for k in range(0, len(group_entries), per):
            chunk = group_entries[k : k + per]
            label = group_title if parts == 1 else f"{group_title} ({k // per + 1}/{parts})"
            if sheets and parts == 1 and len(sheets[-1][0]) + len(chunk) <= MAX_PER_SHEET:
                sheets[-1][0].extend(chunk)
                sheets[-1][1].append((label, group_slug))
            else:
                sheets.append((list(chunk), [(label, group_slug)]))

    for sheet_num, (chunk, names) in enumerate(sheets, start=1):
        sheet_title = "Jarvis · " + " · ".join(label for label, _ in names)
        sheet_slug = "-".join(slug for _, slug in names)
        if sheet_num > 1 and len(names) == 1 and names[0][0].endswith(")"):
            sheet_slug = f"{sheet_slug}-{names[0][0][-4]}"
        out_sheet = out_folder / f"sheet-{sheet_num:02d}-{sheet_slug}.png"
        meta = f"Date: {date_label}   ·   Commit: {commit_label}   ·   Device: {device_label}   ·   {len(chunk)} screens"
        render_grid(
            chunk,
            out_sheet,
            sheet_title,
            meta,
            thumb_w=600,
            cols=min(len(chunk), 4),
            card_pad=16,
            label_h=70,
            route_offset=32,
            gap=24,
            margin=40,
            header_h=120,
            h1_size=40,
            meta_size=22,
            label_size=24,
            route_size=17,
            show_order_badge=True,
        )


def heading_for_filename(name: str) -> str:
    m = re.fullmatch(r"(\d{4}-\d{2}-\d{2})-(\d{2})(\d{2})(?:-(\d{2}))?(?:-(.+))?\.png", name)
    if m:
        base = f"{m.group(1)} {m.group(2)}:{m.group(3)}"
        if m.group(4):
            base += f":{m.group(4)}"
        if m.group(5):
            base += f" ({m.group(5)})"
        return base
    return Path(name).stem


def sheet_title_from_filename(name: str) -> str:
    stem = re.sub(r"^sheet-\d+-", "", Path(name).stem)
    m = re.fullmatch(r"(.+)-(\d+)", stem)
    if m and m.group(1) in SHEET_TITLE_BY_SLUG:
        return f"{SHEET_TITLE_BY_SLUG[m.group(1)]} ({m.group(2)})"
    return SHEET_TITLE_BY_SLUG.get(stem, stem.replace("-", " ").title())


def write_readme(live_dir: Path, readme_path: Path) -> None:
    pngs = sorted(live_dir.glob("*.png"), key=lambda p: p.name, reverse=True)
    lines = [
        "# Jarvis Live Design",
        "",
        "Live-device screen collages, readable area sheets, and full-resolution per-screen captures over adb, newest first.",
        "",
    ]
    for png in pngs:
        stem = png.stem
        title = heading_for_filename(png.name)
        lines.extend([f"## {title}", "", f"![{stem}]({png.name})", ""])

        run_dir = live_dir / stem
        if run_dir.is_dir():
            sheets = sorted((run_dir / "sheets").glob("sheet-*.png"), key=lambda p: p.name)
            screens = sorted((run_dir / "screens").glob("*.png"), key=lambda p: p.name)
            if sheets:
                sheet_links = " · ".join(f"[{sheet_title_from_filename(s.name)}]({stem}/sheets/{s.name})" for s in sheets)
                lines.append(f"- **Readable sheets:** {sheet_links}")
            if screens:
                lines.append(f"- **Full-resolution screens ({len(screens)}):** [{stem}/screens/]({stem}/screens/)")
            if sheets or screens:
                lines.append("")

    readme_path.write_text("\n".join(lines), encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("manifest", type=Path, nargs="?")
    parser.add_argument("out_png", type=Path, nargs="?")
    parser.add_argument("--rebuild", type=Path, default=None, help="rebuild sheets/ from an existing run folder's screens/, no phone needed")
    parser.add_argument("--folder", type=Path, default=None)
    parser.add_argument("--crop-top", type=int, default=0)
    parser.add_argument("--date", default="")
    parser.add_argument("--commit", default="")
    parser.add_argument("--device", default="")
    parser.add_argument("--readme", type=Path, default=None)
    args = parser.parse_args()

    if args.rebuild:
        # 92/3.23 the screens are already cropped; group and label come from the capture script's own list
        run = args.rebuild
        listing = re.findall(r'^\s*"([^"|]+)\|([^"|]+)\|([^"|]+)\|([^"|]+)"\s*$', (Path(__file__).parent / "design-collage.sh").read_text(encoding="utf-8"), re.M)
        by_slug = {slug: (route, label, group) for route, label, group, slug in listing}
        rows = []
        for shot in sorted((run / "screens").glob("*.png")):
            slug = re.sub(r"^\d+-", "", shot.stem)
            route, label, group = by_slug.get(slug, (slug, slug, "custom"))
            rows.append(f"{shot}\t{route}\t{label}\t{group}\t{slug}")
        manifest = run / "manifest.tmp"
        manifest.write_text("\n".join(rows), encoding="utf-8")
        try:
            entries = load_entries(manifest, 0)
        finally:
            manifest.unlink()
        for old in (run / "sheets").glob("sheet-*.png"):
            old.unlink()
        meta = args.date or run.name
        build_readable_sheets(entries, run / "sheets", meta, args.commit or "-", args.device or "-")
        write_readme(run.parent, args.readme or run.parent / "README.md")
        print(f"Rebuilt {len(list((run / 'sheets').glob('sheet-*.png')))} sheets in {run / 'sheets'}")
        return
    if not (args.manifest and args.out_png and args.readme and args.date and args.commit and args.device):
        parser.error("manifest, out_png, --readme, --date, --commit and --device are required")

    out_folder = args.folder or args.out_png.with_suffix("")
    entries = load_entries(args.manifest, args.crop_top)
    # 92/3.22 a run folder holds two sub-folders: sheets/ (to review) and screens/ (one image per screen)
    save_full_res_screens(entries, out_folder / "screens")
    build_overview_collage(entries, args.out_png, args.date, args.commit, args.device)
    build_readable_sheets(entries, out_folder / "sheets", args.date, args.commit, args.device)
    write_readme(args.out_png.parent, args.readme)


if __name__ == "__main__":
    main()
