#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成「比亚迪用车助手」自适应图标 +各密度 legacy 图标。"""
import math
import os
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(ROOT, "app", "src", "main", "res")
LOGIC = 108.0          # 自适应图标画布 108dp
HI = 16                # 超采样倍率
SZ = int(LOGIC * HI)   # 1728


def P(x, y):
    return (x * HI, y * HI)


def bezier(p0, p1, p2, p3, n=40):
    out = []
    for i in range(n + 1):
        t = i / n
        u = 1 - t
        x = u**3 * p0[0] + 3 * u*u*t * p1[0] + 3 * u*t*t * p2[0] + t**3 * p3[0]
        y = u**3 * p0[1] + 3 * u*u*t * p1[1] + 3 * u*t*t * p2[1] + t**3 * p3[1]
        out.append(P(x, y))
    return out


def lerp_color(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def make_background():
    """深科技蓝 → 青蓝渐变 + 右上光晕 + 同心信号弧。"""
    # 低分辨率算渐变再平滑放大，速度快且无色带
    small = 270
    grad = Image.new("RGBA", (small, small))
    px = grad.load()
    c0 = (9, 34, 104)      # #092268
    c1 = (18, 92, 206)     # #125CCE
    c2 = (10, 178, 186)    # #0AB2BA
    for y in range(small):
        for x in range(small):
            t = (x / small * 0.65 + y / small * 0.35)
            col = lerp_color(c0, c1, min(1.0, t * 1.55)) if t < 0.62 else \
                  lerp_color(c1, c2, (t - 0.62) / 0.38)
            px[x, y] = col + (255,)
    bg = grad.resize((SZ, SZ), Image.Resampling.BICUBIC).convert("RGBA")

    # 右上柔和光晕
    glow = Image.new("RGBA", (SZ, SZ), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gd.ellipse([P(42, -8), P(122, 72)], fill=(90, 240, 230, 62))
    glow = glow.filter(ImageFilter.GaussianBlur(SZ * 0.075))
    bg = Image.alpha_composite(bg, glow)

    # 底部深蓝暗角，提升主体对比
    shade = Image.new("RGBA", (SZ, SZ), (0, 0, 0, 0))
    sd = ImageDraw.Draw(shade)
    sd.ellipse([P(-30, 58), P(140, 165)], fill=(4, 18, 66, 85))
    shade = shade.filter(ImageFilter.GaussianBlur(SZ * 0.09))
    bg = Image.alpha_composite(bg, shade)

    # 同心细弧装饰（科技信号感）
    dec = Image.new("RGBA", (SZ, SZ), (0, 0, 0, 0))
    dd = ImageDraw.Draw(dec)
    for r, w, a in [(43, 1.1, 34), (52, 1.4, 24)]:
        dd.arc([P(54 - r, 54 - r), P(54 + r, 54 + r)],
               start=195, end=345, fill=(255, 255, 255, a), width=max(1, int(w * HI)))
    bg = Image.alpha_composite(bg, dec)
    return bg


def make_foreground():
    """中心安全区内的白色流线汽车 + 青绿能量闪电 + 底部轨迹线。"""
    fg = Image.new("RGBA", (SZ, SZ), (0, 0, 0, 0))
    d = ImageDraw.Draw(fg)

    # --- 车底柔和能量轨迹 ---
    track = bezier((26, 79), (42, 76.5), (66, 76.5), (82, 79), 60)
    d.line(track, fill=(96, 245, 222, 175), width=int(1.4 * HI), joint="curve")
    for cx, r, a in [(25.5, 1.4, 140), (82.5, 1.4, 140)]:
        d.ellipse([P(cx - r, 79 - r), P(cx + r, 79 + r)], fill=(120, 255, 232, a))

    # --- 车身主体（流线型 SUV / 轿跑侧视，朝右） ---
    body = [P(24.5, 66.0)]
    body += bezier((24.5, 66.0), (23.8, 60.0), (25.0, 56.5), (29.5, 55.0), 18)
    body += bezier((29.5, 55.0), (33.0, 53.8), (35.5, 48.8), (40.5, 46.6), 20)
    body += bezier((40.5, 46.6), (48.0, 43.6), (57.0, 43.8), (63.8, 47.4), 22)
    body += bezier((63.8, 47.4), (68.0, 49.6), (70.2, 54.2), (74.5, 55.2), 18)
    body += bezier((74.5, 55.2), (79.5, 56.2), (82.8, 58.2), (83.4, 62.6), 16)
    body += bezier((83.4, 62.6), (83.8, 65.6), (83.0, 67.2), (81.0, 67.6), 10)
    # 底部轮拱（从右到左）
    body += [P(77.8, 67.6)]
    for i in range(19):
        a = math.pi * i / 18
        body.append(P(70.4 + 7.4 * math.cos(a), 67.6 - 7.4 * math.sin(a)))
    body += [P(45.4, 67.6)]
    for i in range(19):
        a = math.pi * i / 18
        body.append(P(38.0 + 7.4 * math.cos(a), 67.6 - 7.4 * math.sin(a)))
    body += [P(24.5, 67.6)]
    # body 元素已经是 P() 产生的像素坐标
    d.polygon(body, fill=(255, 255, 255, 255))

    # --- 车窗（深蓝镂空效果，两扇窗 + B 柱） ---
    win_color = (14, 62, 152, 255)
    rear = [P(35.2, 55.0), P(41.0, 49.2)]
    rear += bezier((41.0, 49.2), (44.5, 47.6), (48.5, 47.3), (51.5, 47.5), 14)
    rear += [P(51.5, 55.0), P(35.2, 55.0)]
    d.polygon(rear, fill=win_color)
    front = [P(54.0, 47.6), P(58.0, 47.9)]
    front += bezier((58.0, 47.9), (62.0, 49.4), (65.0, 53.0), (67.2, 55.0), 14)
    front += [P(54.0, 55.0), P(54.0, 47.6)]
    d.polygon(front, fill=win_color)

    # --- 车身腰线青色能量条 ---
    belt = bezier((27.0, 61.4), (44.0, 60.0), (66.0, 60.0), (80.5, 61.2), 40)
    d.line(belt, fill=(52, 224, 212, 235), width=int(1.5 * HI))

    # --- 前大灯发光点 ---
    d.rounded_rectangle([P(79.6, 58.6), P(82.6, 60.4)], radius=int(0.8 * HI),
                        fill=(110, 255, 232, 255))

    # --- 车轮 ---
    wheels = []
    for cx in (38.0, 70.4):
        cy, r = 67.8, 7.1
        wheels.append((cx, cy, r))
        # 深色轮胎
        d.ellipse([P(cx - r, cy - r), P(cx + r, cy + r)], fill=(8, 32, 92, 255))
        # 白色轮圈环
        ri = 4.8
        d.ellipse([P(cx - ri, cy - ri), P(cx + ri, cy + ri)],
                  outline=(240, 252, 255, 255), width=int(1.5 * HI))
        # 青色轴心
        rc = 1.8
        d.ellipse([P(cx - rc, cy - rc), P(cx + rc, cy + rc)], fill=(88, 240, 220, 255))

    # --- 车顶能量闪电（青绿渐变感，白色细描边） ---
    bolt = [(57.5, 25.0), (48.5, 38.2), (54.4, 37.4),
            (50.2, 47.2), (62.8, 32.8), (56.6, 33.6), (61.2, 25.0)]
    bolt_px = [P(x, y) for x, y in bolt]
    d.polygon(bolt_px, fill=(112, 252, 226, 255),
              outline=(255, 255, 255, 230), width=int(0.7 * HI))
    return fg


def rounded_mask(size, radius_ratio, circle=False):
    m = Image.new("L", (size, size), 0)
    md = ImageDraw.Draw(m)
    if circle:
        md.ellipse([0, 0, size - 1, size - 1], fill=255)
    else:
        r = int(size * radius_ratio)
        md.rounded_rectangle([0, 0, size - 1, size - 1], radius=r, fill=255)
    return m


def main():
    bg = make_background()
    fg = make_foreground()
    full = Image.alpha_composite(bg, fg)

    def save(img, path, size):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        out = img.resize((size, size), Image.Resampling.LANCZOS)
        out.save(path, "PNG", optimize=True)

    # 自适应图标的前景/背景（432px = 108dp @ xxxhdpi）
    save(bg, os.path.join(RES, "drawable-xxxhdpi", "ic_launcher_bg.png"), 432)
    save(fg, os.path.join(RES, "drawable-xxxhdpi", "ic_launcher_fg.png"), 432)

    # 兼容 Android 7.1 及以下的 legacy 图标
    densities = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    for den, size in densities.items():
        hi = size * 4
        sq = full.resize((hi, hi), Image.Resampling.LANCZOS)
        sq.putalpha(rounded_mask(hi, 0.225))
        save(sq, os.path.join(RES, "mipmap-" + den, "ic_launcher.png"), size)
        rd = full.resize((hi, hi), Image.Resampling.LANCZOS)
        rd.putalpha(rounded_mask(hi, 0.0, circle=True))
        save(rd, os.path.join(RES, "mipmap-" + den, "ic_launcher_round.png"), size)

    # 预览图（圆角方形 + 圆形 + 安全区示意）
    prev = Image.new("RGB", (1080, 560), (242, 242, 247))
    s = 360
    sq = full.resize((s, s), Image.Resampling.LANCZOS)
    sq.putalpha(rounded_mask(s, 0.225))
    prev.paste(sq, (60, 100), sq)
    rd = full.resize((s, s), Image.Resampling.LANCZOS)
    rd.putalpha(rounded_mask(s, 0.0, circle=True))
    prev.paste(rd, (660, 100), rd)
    prev.save(os.path.join(os.path.dirname(ROOT), "icon_preview.png"))
    print("ICON OK")


if __name__ == "__main__":
    main()
