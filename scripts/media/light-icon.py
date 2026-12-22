#!/usr/bin/env python3
"""Makes Miroir Light's icon: Miroir's, with a small "LIGHT" pill at the bottom.

    scripts/media/light-icon.py [bold-font.ttf]

Writes app/src/light/res/drawable/ic_launcher_foreground.xml from Miroir's own foreground, and
the PNGs Android 7 and older show, from Miroir's. Run it again after Miroir's icon changes.
Needs fontTools and Pillow; the font defaults to Noto Sans Bold.
"""
import os
import re
import subprocess
import sys

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..')
MAIN = os.path.join(ROOT, 'app/src/main/res')
LIGHT = os.path.join(ROOT, 'app/src/light/res')
TEXT = 'LIGHT'
BLUE, WHITE = '#0C6ABA', '#FFFFFF'


def font_path():
    if len(sys.argv) > 1:
        return sys.argv[1]
    return subprocess.check_output(['fc-match', '-f', '%{file}', 'Noto Sans:bold']).decode()


def text_path(font, cap, cx, cy):
    """TEXT as one vector path, capitals {cap} tall, centred on (cx, cy), y pointing down."""
    glyphs = font.getGlyphSet()
    cmap = font.getBestCmap()
    scale = cap / font['OS/2'].sCapHeight
    width = sum(glyphs[cmap[ord(c)]].width for c in TEXT) * scale
    pen = SVGPathPen(glyphs)
    x = cx - width / 2
    for c in TEXT:
        g = glyphs[cmap[ord(c)]]
        # Font units go up from the baseline: flip them, baseline at the bottom of the capitals
        g.draw(TransformPen(pen, (scale, 0, 0, -scale, x, cy + cap / 2)))
        x += g.width * scale
    return re.sub(r'\d+\.\d+', lambda m: ('%.1f' % float(m.group())).rstrip('0').rstrip('.'), pen.getCommands()), width


def vector(font):
    with open(os.path.join(MAIN, 'drawable/ic_launcher_foreground.xml'), encoding='utf-8') as f:
        xml = f.read()
    # Inside the 66 dp every launcher shape shows (of 108 dp, a viewport of 2048)
    cap, cx, cy = 118, 1024, 1478
    d, width = text_path(font, cap, cx, cy)
    h = 236
    w = width + h
    left, top, r = cx - w / 2, cy - h / 2, h / 2
    pill = ('M %.1f %.1f h %.1f a %.1f %.1f 0 0 1 0 %.1f h %.1f a %.1f %.1f 0 0 1 0 %.1f Z'
            % (left + r, top, w - h, r, r, h, -(w - h), r, r, -h))
    badge = f'''
    <!-- Miroir Light's badge, made by scripts/media/light-icon.py -->
    <path
        android:fillColor="{BLUE}"
        android:strokeColor="#FEFEFE"
        android:strokeWidth="36"
        android:pathData="{pill}"/>
    <path
        android:fillColor="{WHITE}"
        android:pathData="{d}"/>

</vector>'''
    xml = re.sub(r'\n</vector>\s*$', badge + '\n', xml)
    xml = xml.replace('<?xml version="1.0" encoding="utf-8"?>\n',
                      '<?xml version="1.0" encoding="utf-8"?>\n<!-- Made by scripts/media/light-icon.py: edit Miroir\'s, then run it -->\n', 1)
    out = os.path.join(LIGHT, 'drawable/ic_launcher_foreground.xml')
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, 'w', encoding='utf-8') as f:
        f.write(xml)


def pngs(path):
    for density in ['mdpi', 'hdpi', 'xhdpi', 'xxhdpi', 'xxxhdpi']:
        for name in ['ic_launcher', 'ic_launcher_round']:
            src = os.path.join(MAIN, f'mipmap-{density}/{name}.png')
            if not os.path.exists(src):
                continue
            icon = Image.open(src).convert('RGBA')
            size = icon.size[0]
            # Drawn four times as big, then shrunk: smooth edges
            k = 4
            big = icon.resize((size * k, size * k), Image.LANCZOS)
            draw = ImageDraw.Draw(big)
            font = ImageFont.truetype(path, int(size * k * 0.13))
            box = draw.textbbox((0, 0), TEXT, font=font, anchor='ls')
            tw, th = box[2] - box[0], -box[1]
            h = th * 2
            w = tw + h
            cx, cy = size * k / 2, size * k * 0.75
            outline = size * k * 0.02
            draw.rounded_rectangle((cx - w / 2 - outline, cy - h / 2 - outline, cx + w / 2 + outline, cy + h / 2 + outline),
                                   radius=h / 2 + outline, fill='#FEFEFE')
            draw.rounded_rectangle((cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), radius=h / 2, fill=BLUE)
            draw.text((cx - tw / 2 - box[0], cy + th / 2), TEXT, font=font, fill=WHITE, anchor='ls')
            out = os.path.join(LIGHT, f'mipmap-{density}/{name}.png')
            os.makedirs(os.path.dirname(out), exist_ok=True)
            small = big.resize((size, size), Image.LANCZOS)
            # Same mode as Miroir's own (RGB for the square one)
            Image.open(src).mode == 'RGB' and (small := small.convert('RGB'))
            small.save(out, optimize=True)


path = font_path()
vector(TTFont(path))
pngs(path)
print('Miroir Light icon written to', os.path.relpath(LIGHT, ROOT))
