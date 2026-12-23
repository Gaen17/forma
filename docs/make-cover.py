"""Draws docs/cover.svg: the animated cover of the README. Run: python3 docs/make-cover.py"""
import math, random
random.seed(17)
GLYPHS = {'F': ['11111', '10000', '10000', '11110', '10000', '10000', '10000'], 'O': ['01110', '10001', '10001', '10001', '10001', '10001', '01110'],
          'R': ['11110', '10001', '10001', '11110', '10100', '10010', '10001'], 'M': ['10001', '11011', '10101', '10101', '10001', '10001', '10001'],
          'A': ['01110', '10001', '10001', '11111', '10001', '10001', '10001']}
# The four built-in wallpapers: accent, tile, night, light behind.
THEMES = [('#ffb27a', '#5a3a28', '#1a110b', '#c9652f'), ('#7fdde3', '#22464f', '#07131c', '#14607a'), ('#ff9fd6', '#54324a', '#101a10', '#3f7a35'), ('#ffa294', '#573630', '#17120f', '#8a4a40')]
W, H, T = 1280, 520, 16
out = []
def cycle(name, prop, index):
    n = len(THEMES)
    steps = ''.join(f'{i * 100 / n:.0f}%,{i * 100 / n + 19:.0f}%{{{prop}:{t[index]}}}' for i, t in enumerate(THEMES))
    return f'@keyframes {name}{{{steps}100%{{{prop}:{THEMES[0][index]}}}}}'
css = [cycle('accent', 'fill', 0), cycle('tile', 'fill', 1), cycle('night', 'fill', 2), cycle('glow', 'stop-color', 3),
       f'.a{{fill:{THEMES[0][0]};animation:accent {T}s infinite}}.t{{fill:{THEMES[0][1]};animation:tile {T}s infinite}}.n{{fill:{THEMES[0][2]};animation:night {T}s infinite}}.g{{stop-color:{THEMES[0][3]};animation:glow {T}s infinite}}',
       '@keyframes in{from{opacity:0;transform:scale(.1)}to{opacity:1;transform:none}}.d{transform-box:fill-box;transform-origin:center;animation:in .7s cubic-bezier(.3,1.6,.5,1) both}',
       '@keyframes beat{0%,100%{transform:scaleY(var(--l))}50%{transform:scaleY(var(--h))}}.b{transform-box:fill-box;transform-origin:bottom;animation:beat var(--s) ease-in-out infinite}',
       '@keyframes rise{from{opacity:0;transform:translateY(26px)}to{opacity:1;transform:none}}.r{animation:rise .9s cubic-bezier(.2,.8,.2,1) both}',
       'text{font-family:Inter,"Segoe UI",Helvetica,Arial,sans-serif;fill:#fff}',
       '@media(prefers-reduced-motion:reduce){*{animation:none!important}}']
def dots(word, x, y, step, r, delay=0.0, cls='a'):
    for n, letter in enumerate(word):
        for j, row in enumerate(GLYPHS[letter]):
            for i, on in enumerate(row):
                if on == '1':
                    cx, cy = x + (n * 6 + i) * step, y + j * step
                    out.append(f'<g class="d" style="animation-delay:{delay + (n * 6 + i) * .035 + j * .03:.2f}s"><circle class="{cls}" cx="{cx:.1f}" cy="{cy:.1f}" r="{r}"/></g>')
def tile(x, y, w, h, cls, delay, inner='', r=20):
    out.append(f'<g class="r" style="animation-delay:{delay}s"><rect class="{cls}" x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}"/>{inner}</g>')
out.append(f'<rect class="n" width="{W}" height="{H}" rx="28"/><rect width="{W}" height="{H}" rx="28" fill="url(#light)"/>')
out.append('<g fill="#fff" opacity=".07">' + ''.join(f'<circle cx="{x}" cy="{y}" r="1.6"/>' for x in range(40, W, 40) for y in range(40, H, 40)) + '</g>')
dots('FORMA', 92, 128, 21.5, 8.4)
out.append('<g class="r" style="animation-delay:1.3s"><text x="84" y="340" font-size="31" font-weight="600">Un launcher que toma la forma de tu fondo</text>'
           '<text x="84" y="382" font-size="21" opacity=".72">Colores vivos, widgets de puntos y pantallas que armas con el dedo.</text></g>')
chips, x = ['Android 13+', 'Galaxy S24 FE', 'Sin librerías', 'Sin internet'], 84
for i, c in enumerate(chips):
    w = 34 + len(c) * 10.2
    out.append(f'<g class="r" style="animation-delay:{1.6 + i * .12:.2f}s"><rect x="{x}" y="414" width="{w:.0f}" height="40" rx="20" fill="#fff" fill-opacity=".1"/><text x="{x + w / 2:.0f}" y="440" font-size="17" text-anchor="middle">{c}</text></g>')
    x += w + 12
# A phone made of tiles, music included.
px, py = 878, 34
out.append(f'<rect x="{px - 12}" y="{py - 12}" width="314" height="540" rx="50" fill="#000" fill-opacity=".55"/><rect class="n" x="{px}" y="{py}" width="290" height="560" rx="40"/><circle cx="{px + 145}" cy="{py + 22}" r="7"/>')
bars = ''
for i in range(11):
    lo, hi = random.uniform(.18, .4), random.uniform(.6, 1)
    bars += f'<g class="b" style="--l:{lo:.2f};--h:{hi:.2f};--s:{random.uniform(.7, 1.5):.2f}s">' + ''.join(f'<circle class="a" cx="{px + 40 + i * 15}" cy="{py + 152 - k * 11}" r="4.3"/>' for k in range(9)) + '</g>'
tile(px + 16, py + 46, 258, 124, 't', .5, bars + f'<circle class="a" cx="{px + 236}" cy="{py + 134}" r="20"/><path class="n" d="M{px + 230} {py + 125}h4v18h-4zM{px + 238} {py + 125}h4v18h-4z"/>')
sun = ''.join(f'<circle class="n" cx="{px + 74 + math.cos(a) * d:.1f}" cy="{py + 240 + math.sin(a) * d:.1f}" r="{3.6}"/>' for d in (0, 11, 22, 38) for a in [k * 2 * math.pi / max(1, d // 2 if d < 30 else 8) for k in range(max(1, d // 2 if d < 30 else 8))])
tile(px + 16, py + 180, 116, 120, 'a', .65, sun)
icons = ''.join(f'<rect x="{px + 158 + i * 54}" y="{py + 196 + j * 50}" width="40" height="40" rx="13" fill="#fff" fill-opacity=".24" stroke="#fff" stroke-opacity=".3"/>' for i in range(2) for j in range(2))
tile(px + 142, py + 180, 132, 120, 't', .8, icons)
month = ''.join(f'<circle {"class=a" if k == 21 else "fill=#fff"} {"" if k >= 21 else "fill-opacity=.35"} cx="{px + 44 + k % 10 * 22.5:.1f}" cy="{py + 340 + k // 10 * 24}" r="{8 if k == 21 else 6}"/>' for k in range(31))
import re
month = re.sub(r'(class|fill|fill-opacity)=([^ "/>]+)', r'\1="\2"', month)
tile(px + 16, py + 310, 258, 126, 't', .95, month)
svg = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" role="img" aria-label="Forma, un launcher para Android que toma los colores de tu fondo"><style>{"".join(css)}</style><defs><radialGradient id="light" cx=".78" cy=".2" r=".8"><stop class="g" stop-opacity=".55"/><stop class="g" offset="1" stop-opacity="0"/></radialGradient><clipPath id="edge"><rect width="{W}" height="{H}" rx="28"/></clipPath></defs><g clip-path="url(#edge)">{"".join(out)}</g></svg>'
open(__file__.replace('make-cover.py', 'cover.svg'), 'w').write(svg)
print(len(svg) // 1024, 'KB')
