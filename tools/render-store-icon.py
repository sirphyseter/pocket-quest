# Renders app/src/main/res/drawable/ic_launcher_foreground.xml on the adaptive-icon background (#241C42),
# cropped to the 72dp visible area of the 108dp adaptive canvas, as a 512x512 store icon.
import sys
from PIL import Image, ImageDraw
SS = 4; OUT = 512; S = OUT * SS
k = S / 72.0
def P(x, y): return ((x - 18) * k, (y - 18) * k)
img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
bg = Image.new("RGBA", (S, S), "#241C42")
mask = Image.new("L", (S, S), 0)
ImageDraw.Draw(mask).rounded_rectangle((0, 0, S - 1, S - 1), radius=int(S * 0.22), fill=255)
img.paste(bg, (0, 0), mask)
d = ImageDraw.Draw(img)
def circle(cx, cy, r, c):
    x0, y0 = P(cx - r, cy - r); x1, y1 = P(cx + r, cy + r); d.ellipse((x0, y0, x1, y1), fill=c)
circle(54, 52, 20, "#B8860B")
circle(54, 50, 20, "#FFC83D")
circle(54, 50, 15, "#FFE08A")
pts = [(54, 39)]
for dx, dy in [(3.8, 7.7), (8.5, 1.2), (-6.1, 6), (1.4, 8.4), (-7.6, -4), (-7.6, 4), (1.4, -8.4), (-6.1, -6), (8.5, -1.2)]:
    pts.append((pts[-1][0] + dx, pts[-1][1] + dy))
d.polygon([P(*p) for p in pts], fill="#B8860B")
# XP bar: rounded track 30..78 x 76..82, green fill 30..61 with rounded left end
x0, y0 = P(30, 76); x1, y1 = P(78, 82)
d.rounded_rectangle((x0, y0, x1, y1), radius=3 * k, fill="#0E0A1C")
circle(33, 79, 3, "#3DDC97")
a0, b0 = P(33, 76); a1, b1 = P(61, 82)
d.rectangle((a0, b0, a1, b1), fill="#3DDC97")
img.resize((OUT, OUT), Image.LANCZOS).save(sys.argv[1])
