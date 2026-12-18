#!/usr/bin/env python3
"""Спокойные обои для лаунчера: мягкие пятна света на почти чёрном, без фото.

Каждые обои — тёмная база и несколько больших размытых пятен цвета. Считаем в линейном
свете, добавляем лёгкое зерно (иначе тёмные градиенты на телевизоре идут полосами),
сохраняем JPEG 1920×1080. Верх и низ кадра остаются самыми тёмными: там часы и док.

    python3 prototype/tools/make_wallpapers.py            # graphite и ember
    python3 prototype/tools/make_wallpapers.py dusk ink   # любые другие из WALLS
"""
from pathlib import Path

import numpy as np
from PIL import Image

W, H = 1920, 1080
OUT = Path(__file__).resolve().parent.parent / "wallpapers"


def lin(hex_):
    c = np.array([int(hex_[i:i + 2], 16) for i in (1, 3, 5)], float) / 255
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def srgb(x):
    x = np.clip(x, 0, 1)
    return np.where(x <= 0.0031308, x * 12.92, 1.055 * x ** (1 / 2.4) - 0.055)


# (база, [(x, y, радиус по x, радиус по y, цвет, сила)]) — координаты в долях кадра
WALLS = {
    "graphite": ("#0b0b0d", [(.18, .30, .55, .45, "#3a3936", .55), (.85, .85, .5, .4, "#1f2228", .6)]),
    "dusk":     ("#07080f", [(.78, .72, .55, .38, "#5a3550", .55), (.25, .55, .6, .45, "#1b2a55", .6),
                             (.55, .95, .5, .22, "#8a4a3a", .35)]),
    "ember":    ("#0a0807", [(.50, 1.05, .75, .40, "#a8501e", .45), (.15, .80, .40, .30, "#5a2a18", .4)]),
    "fjord":    ("#060b0c", [(.30, .70, .65, .45, "#123f44", .6), (.85, .40, .45, .40, "#1e3550", .45)]),
    "sand":     ("#0d0b09", [(.70, .60, .60, .45, "#5c4a36", .5), (.20, .90, .50, .30, "#3a3026", .5)]),
    "ink":      ("#050608", [(.60, .45, .70, .55, "#141c2c", .7)]),
}


def make(name, base, blobs, seed):
    y, x = np.mgrid[0:H, 0:W]
    x, y = x / W, y / H
    img = np.ones((H, W, 3)) * lin(base)
    for bx, by, rx, ry, col, k in blobs:
        g = np.exp(-(((x - bx) / rx) ** 2 + ((y - by) / ry) ** 2) * 2.2)
        img += g[..., None] * lin(col) * k
    # притемняем полосы, где лежат часы (верх) и док (низ)
    shade = 1 - 0.35 * np.exp(-(y / 0.18) ** 2) - 0.25 * np.exp(-((1 - y) / 0.25) ** 2)
    img *= shade[..., None]
    out = srgb(img)
    # затемнение для читаемости, как было в CSS у темы «Чистая» (#readab): верх 50 % → 0 к 28 % высоты,
    # низ 82 % → 35 % к 45 % → 0 к 70 %. В CSS такой градиент на телевизоре шёл полосами, здесь он под зерном.
    top = np.clip(0.5 * (1 - y / 0.28), 0, 1)
    b = 1 - y
    bot = np.where(b < 0.45, 0.82 + (0.35 - 0.82) * b / 0.45, np.clip(0.35 * (1 - (b - 0.45) / 0.25), 0, 1))
    out = out * ((1 - top) * (1 - bot))[..., None] * 255
    # зерно против полос: на тёмных градиентах 8 бит панели не хватает, шум ±2 уровня их разбивает.
    # Отдельно по каналам и без прореживания цвета в JPEG, иначе сжатие сглаживает зерно обратно в полосы.
    out += np.random.default_rng(seed).normal(0, 1.8, (H, W, 3))
    Image.fromarray(np.clip(np.round(out), 0, 255).astype(np.uint8)).save(
        OUT / f"{name}.jpg", quality=95, subsampling=0, optimize=True)


if __name__ == "__main__":
    import sys
    only = sys.argv[1:] or ["graphite", "ember"]          # в прототипе оставили эти два
    for i, (name, (base, blobs)) in enumerate(WALLS.items()):
        if name in only:
            make(name, base, blobs, i)
            print(name, (OUT / f"{name}.jpg").stat().st_size // 1024, "KB")
