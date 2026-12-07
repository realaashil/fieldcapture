#!/usr/bin/env bash
# Regenerates the labelled eval fixture images from scratch with ImageMagick.
# Deterministic, no network. Ground truth lives in manifest.json (checked in).
#
# Frames are SYNTHETIC but carry known ground truth, derived from the same two
# subjects as the live demo (a water-heater nameplate and a water-damaged wall),
# under normal / low-light / degraded conditions. The eval report says so plainly.
set -euo pipefail
cd "$(dirname "$0")"

FB=/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf
PLATE_BG='#14171c'

plate() { # out "multiline text"
  convert -seed 1337 -size 640x840 -background "$PLATE_BG" -fill '#eef1f5' -font "$FB" \
    -gravity center caption:"$2" \
    -bordercolor "$PLATE_BG" -border 40 \
    -attenuate 0.5 +noise Gaussian -quality 88 "$1"
}

wall() { # out "multiline text" tint
  # Full-frame plaster texture (grain across every tile so framing/coverage is high),
  # several water stains, and a legible damage caption the VLM reads.
  convert -seed 1337 -size 720x940 "xc:$3" \
    -attenuate 2.2 +noise Gaussian -blur 0x0.6 \
    -fill '#5f4a39' -draw "ellipse 360,300 200,140 0,360" \
    -fill '#4a3929' -draw "ellipse 260,470 140,110 0,360" \
    -fill '#6b5742' -draw "ellipse 500,330 110,90 0,360" \
    -fill '#574434' -draw "ellipse 170,210 90,70 0,360" \
    -fill '#6f5a44' -draw "ellipse 560,650 120,100 0,360" \
    -blur 0x2 \
    -attenuate 0.9 +noise Gaussian \
    -gravity center -fill '#141414' -font "$FB" -pointsize 31 -annotate +0+0 "$2" \
    -quality 88 "$1"
}

# Derive labelled variants a,b,c,e (usable), d1..d3 (low light), blur/glare (degraded).
variants() { # base.png prefix bg
  local base="$1" p="$2" bg="$3"
  cp "$base" "$p-a.jpg"
  convert "$base" -gravity center -crop 86%x86%+0+0 +repage -resize 720x940\! "$p-b.jpg"
  convert "$base" -background "$bg" -rotate 3 -gravity center -crop 720x940+0+0 +repage "$p-c.jpg"
  convert -seed 1337 "$base" -attenuate 0.6 +noise Gaussian -modulate 108 "$p-e.jpg"
  convert "$base" -evaluate multiply 0.16 "$p-d1.jpg"   # darkest
  convert "$base" -evaluate multiply 0.24 "$p-d2.jpg"
  convert "$base" -evaluate multiply 0.34 "$p-d3.jpg"   # mildly dim (labelled usable)
  convert "$base" -blur 0x18 "$p-blur.jpg"                                  # heavy motion/defocus
  convert "$base" -fill white -colorize 52% -modulate 185 -blur 0x3 "$p-glare.jpg"  # blown-out glare
}

echo "Rendering nameplates…"
plate _np_rheem.png "DANGER - RISK OF ELECTRIC SHOCK
RHEEM
RESIDENTIAL ELECTRIC WATER HEATER
MODEL  XE40M06ST45U1
SERIAL  1609R123456
MFG DATE  2016-09
CAPACITY 40 GAL   240V   4500W
WARNING: Disconnect power before servicing."
variants _np_rheem.png np-rheem "$PLATE_BG"

plate _np_carrier.png "CARRIER
GAS FURNACE
MODEL  58STA070
SERIAL  2109A045612
MFG DATE  2021-09
INPUT 70000 BTU/H   115V 60Hz
WARNING: Risk of fire. Keep clearances."
variants _np_carrier.png np-carrier "$PLATE_BG"

echo "Rendering damage walls…"
wall _dmg_kitchen.png "KITCHEN - NORTH WALL
water staining on drywall
approx 3 ft x 2 ft (6 sq ft)
drywall soft to touch" '#b8a890'
variants _dmg_kitchen.png dmg-kitchen '#b8a890'

wall _dmg_bath.png "BATHROOM - CEILING
mold growth, black spotting
approx 3 ft x 3 ft (9 sq ft)
moisture from roof leak" '#9fa7a0'
variants _dmg_bath.png dmg-bath '#9fa7a0'

echo "Rendering gate-negative junk frames…"
convert -seed 1337 -size 720x940 xc:'#8a8a8a' -attenuate 0.05 +noise Gaussian junk-flat.jpg
convert -size 720x940 xc:'#050505' junk-dark.jpg
convert -size 720x940 xc:'#1e1e1e' \( _np_rheem.png -resize 150x195 \) -gravity center -composite junk-far1.jpg
convert -size 720x940 xc:'#242420' \( _dmg_kitchen.png -resize 170x150 \) -gravity center -composite junk-far2.jpg
convert _np_carrier.png -motion-blur 0x40+20 junk-motion.jpg
convert -size 720x940 gradient:'#303030'-'#101010' junk-gradient.jpg

rm -f _np_rheem.png _np_carrier.png _dmg_kitchen.png _dmg_bath.png
echo "Done. $(ls -1 *.jpg | wc -l) frames generated."
