"""Build the four original outline tab icons. Development-only: requires Pillow."""
from pathlib import Path
from PIL import Image, ImageDraw

TARGET = Path(__file__).resolve().parents[1] / '用户端/src/static/tabs'
SCALE = 4

def build(name, color, active=False):
    canvas = Image.new('RGBA', (96 * SCALE, 96 * SCALE))
    pen = ImageDraw.Draw(canvas)
    def line(points):
        pen.line([(x*SCALE, y*SCALE) for x, y in points], fill=color, width=6*SCALE, joint='curve')
        for x, y in (points[0], points[-1]):
            pen.ellipse(((x-3)*SCALE, (y-3)*SCALE, (x+3)*SCALE, (y+3)*SCALE), fill=color)
    def rounded(box, radius):
        pen.rounded_rectangle(tuple(v*SCALE for v in box), radius*SCALE, outline=color, width=6*SCALE)
    if name == 'home':
        line([(15, 43), (48, 15), (81, 43)])
        line([(25, 40), (25, 78), (41, 78), (41, 56), (55, 56), (55, 78), (71, 78), (71, 40)])
    elif name == 'orders':
        rounded((22, 16, 75, 81), 9)
        for y in (33, 49, 65):
            line([(35, y), (39, y)])
            line([(49, y), (62, y)])
    elif name == 'messages':
        # One continuous speech outline, matching the line weight of the other tabs.
        line([(27, 18), (72, 18), (80, 26), (80, 63), (72, 71), (42, 71), (22, 83), (22, 71), (16, 63), (16, 26), (24, 18), (27, 18)])
        line([(32, 36), (64, 36)])
        line([(32, 52), (55, 52)])
    elif name == 'person':
        pen.ellipse((33*SCALE, 14*SCALE, 63*SCALE, 44*SCALE), outline=color, width=6*SCALE)
        line([(19, 80), (19, 70), (25, 59), (38, 54), (58, 54), (71, 59), (77, 70), (77, 80), (19, 80)])
    return canvas.resize((96, 96), Image.Resampling.LANCZOS)

if __name__ == '__main__':
    TARGET.mkdir(parents=True, exist_ok=True)
    for icon in ('home', 'orders', 'messages', 'person'):
        for suffix, color in (('', '#666666'), ('_active', '#242424')):
            build(icon, color, active=bool(suffix)).save(TARGET / f'campus_{icon}{suffix}.png')
    print('Built 8 tab icons')
