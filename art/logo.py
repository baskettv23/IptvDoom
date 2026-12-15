"""Logo original de IptvDoom: guerrero con casco de cuernos, aura violeta y azul.
Ilustración propia (no es ningún personaje existente). Salida: PNG 1024x1024."""
import math, random, sys
import cairocffi as cairo
import numpy as np
import cv2

S = 1024
random.seed(7)


def surface():
    s = cairo.ImageSurface(cairo.FORMAT_ARGB32, S, S)
    return s, cairo.Context(s)


def to_np(s):
    a = np.ndarray((S, S, 4), np.uint8, s.get_data()).copy()
    return a  # BGRA premultiplicado


def figure_path(c):
    """Silueta: casco con cuernos, hombreras y brazos cruzados. Centrada."""
    cx = S / 2
    c.new_path()
    # hombros y torso (base del círculo)
    c.move_to(cx - 470, S)
    c.curve_to(cx - 470, 820, cx - 400, 700, cx - 250, 660)   # hombro izq
    c.curve_to(cx - 200, 645, cx - 150, 640, cx - 110, 610)   # cuello izq
    c.line_to(cx - 105, 560)
    # casco: lado izquierdo y cuerno izquierdo
    c.curve_to(cx - 150, 540, cx - 175, 470, cx - 165, 400)
    c.curve_to(cx - 230, 380, cx - 300, 330, cx - 330, 200)   # cuerno sube
    c.curve_to(cx - 270, 290, cx - 220, 320, cx - 150, 330)   # cuerno vuelve
    c.curve_to(cx - 140, 300, cx - 120, 270, cx - 95, 255)
    # cresta con picos
    c.line_to(cx - 70, 190)
    c.line_to(cx - 40, 245)
    c.line_to(cx, 150)
    c.line_to(cx + 40, 245)
    c.line_to(cx + 70, 190)
    c.line_to(cx + 95, 255)
    # lado derecho (simétrico)
    c.curve_to(cx + 120, 270, cx + 140, 300, cx + 150, 330)
    c.curve_to(cx + 220, 320, cx + 270, 290, cx + 330, 200)
    c.curve_to(cx + 300, 330, cx + 230, 380, cx + 165, 400)
    c.curve_to(cx + 175, 470, cx + 150, 540, cx + 105, 560)
    c.line_to(cx + 110, 610)
    c.curve_to(cx + 150, 640, cx + 200, 645, cx + 250, 660)
    c.curve_to(cx + 400, 700, cx + 470, 820, cx + 470, S)
    c.close_path()


def draw():
    # 1) fondo: nebulosa violeta/azul
    bg = np.zeros((S, S, 3), np.float32)
    yy, xx = np.mgrid[0:S, 0:S].astype(np.float32)
    d = np.hypot(xx - S / 2, yy - S * 0.42) / (S * 0.7)
    bg[..., 0] = 60 + 120 * np.clip(1 - d, 0, 1)   # B
    bg[..., 1] = 10 + 30 * np.clip(1 - d, 0, 1)    # G
    bg[..., 2] = 40 + 90 * np.clip(1 - d, 0, 1)    # R
    noise = cv2.resize(np.random.RandomState(3).rand(16, 16).astype(np.float32), (S, S), interpolation=cv2.INTER_CUBIC)
    noise2 = cv2.resize(np.random.RandomState(9).rand(48, 48).astype(np.float32), (S, S), interpolation=cv2.INTER_CUBIC)
    n = (noise * 0.7 + noise2 * 0.3)[..., None]
    bg = bg * (0.55 + 0.9 * n)
    bg = np.clip(bg, 0, 255).astype(np.uint8)

    # 2) aura: llamas/rayos de energía saliendo de la silueta
    s, c = surface()
    c.set_line_cap(cairo.LINE_CAP_ROUND)
    for i in range(140):
        a = random.uniform(-math.pi * 0.95, -math.pi * 0.05)
        r0 = random.uniform(170, 260)
        x0, y0 = S / 2 + math.cos(a) * r0 * 1.3, S * 0.5 + math.sin(a) * r0
        c.move_to(x0, y0)
        L = random.uniform(120, 360)
        x, y = x0, y0
        for k in range(6):
            a2 = a + random.uniform(-0.35, 0.35)
            x += math.cos(a2) * L / 6
            y += math.sin(a2) * L / 6 - 6
            c.line_to(x, y)
        col = random.choice([(0.55, 0.35, 1), (0.35, 0.6, 1), (0.8, 0.5, 1)])
        c.set_source_rgba(*col, random.uniform(0.25, 0.7))
        c.set_line_width(random.uniform(3, 10))
        c.stroke()
    aura = to_np(s)

    # rayos eléctricos
    s2, c2 = surface()
    for i in range(9):
        a = random.uniform(-math.pi, 0)
        x, y = S / 2 + math.cos(a) * 200, S * 0.48 + math.sin(a) * 200
        c2.move_to(x, y)
        for k in range(10):
            x += math.cos(a) * 30 + random.uniform(-25, 25)
            y += math.sin(a) * 30 + random.uniform(-25, 25)
            c2.line_to(x, y)
        c2.set_source_rgba(0.85, 0.9, 1, 0.9)
        c2.set_line_width(3)
        c2.stroke()
    bolts = to_np(s2)

    # 3) silueta y luz de borde
    s3, c3 = surface()
    figure_path(c3)
    c3.set_source_rgba(0.03, 0.02, 0.08, 1)
    c3.fill_preserve()
    c3.set_source_rgba(0.75, 0.6, 1, 1)
    c3.set_line_width(7)
    c3.stroke()
    cx = S / 2
    # gema en el pecho
    c3.new_path()
    c3.move_to(cx, 700); c3.line_to(cx + 45, 760); c3.line_to(cx, 820); c3.line_to(cx - 45, 760); c3.close_path()
    c3.set_source_rgba(0.55, 0.4, 1, 1)
    c3.fill()
    # líneas de armadura en el casco
    c3.set_source_rgba(0.5, 0.45, 0.95, 0.8)
    c3.set_line_width(4)
    c3.move_to(cx, 175); c3.line_to(cx, 470); c3.stroke()
    for sign in (1, -1):
        c3.move_to(cx + sign * 20, 380); c3.curve_to(cx + sign * 90, 390, cx + sign * 130, 440, cx + sign * 120, 520); c3.stroke()
        c3.move_to(cx + sign * 160, 690); c3.curve_to(cx + sign * 260, 700, cx + sign * 340, 760, cx + sign * 380, 840); c3.stroke()
    fig = to_np(s3)

    # 4) ojos brillantes
    s4, c4 = surface()
    for sign in (1, -1):
        c4.new_path()
        c4.move_to(cx + sign * 18, 432)
        c4.line_to(cx + sign * 95, 405)
        c4.line_to(cx + sign * 88, 428)
        c4.line_to(cx + sign * 22, 448)
        c4.close_path()
        c4.set_source_rgba(1, 1, 1, 1)
        c4.fill()
    eyes = to_np(s4)

    # composición
    out = bg.astype(np.float32)

    def add_glow(layer, color_boost, blur, strength):
        rgb = layer[..., :3].astype(np.float32)
        small = cv2.resize(rgb, (S // 4, S // 4), interpolation=cv2.INTER_AREA)
        small = cv2.GaussianBlur(small, (0, 0), blur)
        g = cv2.resize(small, (S, S), interpolation=cv2.INTER_LINEAR)
        return g * strength * np.array(color_boost, np.float32)

    out += add_glow(aura, (1.0, 0.8, 1.0), 10, 2.2)
    out += aura[..., :3].astype(np.float32) * 0.9
    out += add_glow(bolts, (1, 1, 1), 4, 1.5) + bolts[..., :3] * 0.8
    out += add_glow(fig, (1.2, 0.7, 1.1), 6, 1.6)          # halo del borde
    a = fig[..., 3:4].astype(np.float32) / 255
    out = out * (1 - a) + fig[..., :3].astype(np.float32)
    out += add_glow(eyes, (1.0, 0.85, 1.0), 5, 3.0)
    ea = eyes[..., 3:4].astype(np.float32) / 255
    out = out * (1 - ea) + np.array([255, 235, 240], np.float32) * ea
    out = np.clip(out, 0, 255).astype(np.uint8)
    # viñeta
    v = np.clip(1.25 - np.hypot(xx - S / 2, yy - S / 2) / (S * 0.62), 0.35, 1)[..., None]
    out = (out.astype(np.float32) * v).astype(np.uint8)
    return out


if __name__ == "__main__":
    img = draw()
    cv2.imwrite(sys.argv[1], img)
    # vista previa recortada en círculo, como en el lanzador
    m = np.zeros((S, S), np.uint8)
    cv2.circle(m, (S // 2, S // 2), S // 2 - 4, 255, -1, cv2.LINE_AA)
    prev = np.full((S, S, 3), 70, np.uint8)
    prev = np.where(m[..., None] > 0, img, prev)
    cv2.imwrite(sys.argv[2], prev)
