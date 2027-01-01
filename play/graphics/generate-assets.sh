#!/usr/bin/env bash
# Regenerate the Google Play image assets from the committed Roborazzi goldens.
# Requires ImageMagick 7 (`magick`) and macOS Arial fonts.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
GOLDENS="$ROOT/app/src/test/screenshots"
GRAPHICS="$ROOT/play/graphics"
SHOTS="$ROOT/play/screenshots"
FG="$ROOT/app/src/main/res/drawable-nodpi/ic_launcher_foreground_image.png"

FONT_BOLD="/System/Library/Fonts/Supplemental/Arial Bold.ttf"
FONT_REG="/System/Library/Fonts/Supplemental/Arial.ttf"

command -v magick >/dev/null || { echo "ImageMagick 7 (magick) is required" >&2; exit 1; }
[[ -f "$FONT_BOLD" && -f "$FONT_REG" ]] || {
  echo "Arial fonts not found; set FONT_BOLD/FONT_REG in this script" >&2
  exit 1
}

mkdir -p "$GRAPHICS" "$SHOTS"

echo "==> 512x512 Play icon"
magick -size 512x512 "gradient:#30577C-#2883AC" \
  \( "$FG" -resize 512x512 \) -composite \
  -alpha on -type TrueColorAlpha -depth 8 \
  "PNG32:$GRAPHICS/icon-512.png"

echo "==> 1024x500 feature graphic"
magick -size 1024x500 "gradient:#30577C-#2883AC" \
  -fill 'rgba(255,255,255,0.10)' -draw "circle 950,20 1140,20" \
  -fill 'rgba(255,255,255,0.06)' -draw "circle 60,500 220,500" \
  -fill 'rgba(255,255,255,0.14)' -draw "roundrectangle 656,82 986,418 40,40" \
  \( "$GRAPHICS/icon-512.png" -resize 300x300 \) -geometry +671+100 -composite \
  -gravity northwest \
  -fill white -font "$FONT_BOLD" -pointsize 68 -annotate +80+128 "Open Liene" \
  -fill '#D6E3F5' -font "$FONT_REG" -pointsize 32 -annotate +80+210 "Photo Printer" \
  -fill '#D6E3F5' -font "$FONT_REG" -pointsize 22 -annotate +80+275 "Print photos from any gallery app" \
  -fill '#A8C8E8' -font "$FONT_BOLD" -pointsize 14 -kerning 2 -annotate +80+338 "UNOFFICIAL  ·  OPEN SOURCE" \
  -alpha off -type TrueColor -depth 8 "$GRAPHICS/feature-graphic-1024x500.png"

echo "==> Play screenshots (24-bit RGB, no alpha)"
declare -a SHOT_PAIRS=(
  "editor/empty.png:01-share-a-photo.png"
  "editor/loaded.png:02-frame-your-photo.png"
  "collage/editor.png:03-collage-layouts.png"
  "collage/frame-editor.png:04-fine-tune-collage.png"
  "editor/print-confirmation.png:05-print-confirmation.png"
)
for pair in "${SHOT_PAIRS[@]}"; do
  src="${pair%%:*}"
  dst="${pair##*:}"
  magick "$GOLDENS/$src" \
    -background '#F1F3F6' -alpha remove -alpha off -type TrueColor -depth 8 \
    -strip "$SHOTS/$dst"
done

echo "==> README screenshots"
cp "$SHOTS/02-frame-your-photo.png" "$ROOT/docs/app.png"
cp "$SHOTS/03-collage-layouts.png" "$ROOT/docs/collage.png"

echo "Done. Assets in $GRAPHICS and $SHOTS"
