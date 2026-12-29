"""Makes res/raw/hand.txt, the single line letters Claude writes with, from the Hershey fonts.
Usage: pip install Hershey-Fonts, then python3 hand.py > ../res/raw/hand.txt
One line per letter: code point, width, then its lines as x,y pairs. The base line is y = 0, capitals are 21 high, y grows downwards."""
from HersheyFonts import HersheyFonts

def font(name):
    f = HersheyFonts(); f.load_default_font(name)
    return f._HersheyFonts__glyphs

def lines(g):
    out = []
    for s in g.strokes:
        p = [(x - g.left_offset, y - 9) for x, y in s]
        if p: out.append(p)
    return g.char_width, out

latin, greek, signs = font('futural'), font('greeks'), font('mathlow')
hand = {}
for c in map(chr, range(32, 127)): hand[c] = lines(latin[c])
hand['-'] = (18, [[(4, -9), (14, -9)]])
for k, c in zip('abcdefghijklmnopqrstuvwx', 'αβγδεζηθικλμνξοπρστυφχψω'): hand[c] = lines(greek[k])
for k, c in zip('ABCDEFGHIJKLMNOPQRSTUVWX', 'ΑΒΓΔΕΖΗΘΙΚΛΜΝΞΟΠΡΣΤΥΦΧΨΩ'): hand[c] = lines(greek[k])
for k, c in {'!': '±', '"': '∓', '#': '×', '$': '·', '&': '≤', "'": '≥', ':': '∏', ';': '∑', '?': '≠', '@': '≡', '^': '∝', '_': '∞', '`': '°',
             'd': '⊂', 'e': '∪', 'f': '⊃', 'g': '∩', 'h': '∈', 'i': '→', 'j': '↑', 'k': '←', 'l': '↓', 'm': '∂', 'n': '∇', 'p': '∫',
             'v': '∃', 'x': '÷', 'y': '∥', 'z': '⊥', '|': '∠', '~': '∴'}.items(): hand[c] = lines(signs[k])
hand['µ'] = hand['μ']; hand['−'] = (22, [[(3, -9), (19, -9)]]); hand['–'] = hand['−']; hand['—'] = (30, [[(3, -9), (27, -9)]])
w, l = hand['~']; hand['≈'] = (w, [[(x, y - 3) for x, y in s] for s in l] + [[(x, y + 4) for x, y in s] for s in l])
hand['⇒'] = (26, [[(3, -12), (20, -12)], [(3, -6), (20, -6)], [(16, -16), (23, -9), (16, -2)]])
hand['⇔'] = (30, [[(8, -12), (22, -12)], [(8, -6), (22, -6)], [(20, -16), (27, -9), (20, -2)], [(10, -16), (3, -9), (10, -2)]])
hand['•'] = (12, [[(5, -9), (6, -10), (7, -9), (6, -8), (5, -9)]]); hand['✓'] = (20, [[(3, -7), (8, -1), (17, -17)]])
hand['ℓ'] = hand['l']; hand['’'] = hand["'"]; hand['“'] = hand['”'] = hand['„'] = hand['"']
hand['∡'] = hand['∠']; hand['ϕ'] = hand['φ']; hand['ϵ'] = hand['ε']; hand['ß'] = hand['β']
for c in '.,:;': hand[c] = (hand[c][0], [[(x, y + 4) for x, y in s] for s in hand[c][1]])  # down to the base line
hand['.'][1].append([(4, -1), (4, 0)])
def high(c): return min(y for s in hand[c][1] for x, y in s)
for c, base, mark in [(a, b, m) for a, b, m in zip('äöüÄÖÜéèàêçñ', 'aouAOUeeaecn', '::::::/\\\\^,~')]:
    w, l = hand[base]; t = high(base) - 3; m = w / 2
    add = {':': [[(m - 4, t), (m - 4, t - 1)], [(m + 4, t), (m + 4, t - 1)]], '/': [[(m - 2, t), (m + 3, t - 5)]], '\\': [[(m + 2, t), (m - 3, t - 5)]],
           '^': [[(m - 4, t), (m, t - 5), (m + 4, t)]], ',': [[(m, 0), (m + 1, 4), (m - 2, 6)]], '~': [[(m - 5, t), (m - 2, t - 2), (m + 2, t), (m + 5, t - 2)]]}[mark]
    hand[c] = (w, l + add)
for c in sorted(hand):
    w, l = hand[c]
    print(' '.join([str(ord(c)), '%g' % w] + [','.join('%g,%g' % p for p in s) for s in l]))
