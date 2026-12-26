#!/usr/bin/env python3
"""Simulador do filtro de segunda ordem do Steady (porta fiel de step() em native/foxycore/src/steady.rs).

Roda trajetórias sintéticas de tremor, caminhada e panorâmica e compara o multiplicador de banda por eixo.
Uso:  python tools/steady/sim_filter.py
Evidência de bancada. Não substitui a validação no aparelho.
"""
import math
import numpy as np

FPS = 30.0
DT = 1 / FPS
MODES = {1: (1.060, 1.11, 10.0), 2: (1.11, 1.21, 5.4), 3: (1.16, 1.30, 3.6)}  # base, máximo, omega
NAMES = {1: "Natural", 2: "Cinema", 3: "Caminhada"}


def hand(n, rms, rng, lo=0.7, hi=4.5, k=12):
    t = np.arange(n) * DT
    x = np.zeros(n)
    fr = rng.uniform(lo, hi, k)
    for f, a, p in zip(fr, 1.0 / fr, rng.uniform(0, 2 * np.pi, k)):
        x += a * np.sin(2 * np.pi * f * t + p)
    return x * rms / x.std()


def pan_profile(n, starts, v0=0.4, up=0.3, hold=1.5):
    v = np.zeros(n)
    for s in starts:
        for i in range(n):
            u = (i - s) * DT
            if 0 <= u < up:
                v[i] = v0 * u / up
            elif up <= u < up + hold:
                v[i] = v0
            elif up + hold <= u < 2 * up + hold:
                v[i] = v0 * (1 - (u - up - hold) / up)
    return np.cumsum(v) * DT


def scenario(name, axis, n=900, seed=7):
    rng = np.random.default_rng(seed + axis)
    t = np.arange(n) * DT
    amp = 1.0 if axis == 0 else 1.8  # a oscilação vertical do passo é maior
    bob = amp * (0.008 * np.sin(2 * np.pi * 1.9 * t + 1) + 0.006 * np.sin(2 * np.pi * 0.95 * t))
    if name == "walk":
        return hand(n, 0.0035, rng) + bob
    if name == "walkpan":
        return hand(n, 0.0035, rng) + bob + pan_profile(n, (150,), v0=0.15, up=0.5, hold=3)
    if name == "purepan":
        return pan_profile(n, (90,))


def follower(r, mode, k=1.0):
    base, maximum, omega = MODES[mode]
    omega *= k
    bound = 0.5 * (1 - 1 / maximum)
    sm = lambda p: p * p * (3 - 2 * p)
    E = S = vel = 0.0
    prev = r[0]
    alpha = 1 - math.exp(-DT / 0.18)
    Es = []
    for x in r:
        d = x - prev
        prev = x
        vel += alpha * (d / DT - vel)
        pan = min(1, max(0, (abs(vel) - 0.14) / 0.20))
        err = E + d
        edge = min(1, max(0, (abs(err) / bound - 0.5) * 2))
        rate = omega + 24 * sm(pan) + 17 * edge * edge
        h = math.exp(-rate * DT)
        b = rate * err - S
        E = max(-bound, min(bound, (err + b * DT) * h))
        S = max(-2, min(2, (S + rate * b * DT) * h))
        Es.append(E)
    Es = np.array(Es)
    return r - Es, Es, bound


def accel_rms(x):
    return np.sqrt(np.mean(np.diff(x, 2) ** 2))


if __name__ == "__main__":
    print("Razão de aceleração residual (menor = mais suave) e uso do recorte, eixo vertical")
    for mode in (2, 3):
        print(f"\n{NAMES[mode]}")
        print(" k_y    caminhada   uso p99   cam+pan   uso p99   pico em pan pura")
        for k in (1.0, 0.9, 0.85, 0.8, 0.7):
            out = []
            for sc in ("walk", "walkpan"):
                r = scenario(sc, 1)
                s, E, bound = follower(r, mode, k)
                out += [accel_rms(s[60:]) / accel_rms(r[60:]), 100 * np.percentile(abs(E[60:]), 99) / bound]
            r = scenario("purepan", 1)
            s, E, bound = follower(r, mode, k)
            out.append(100 * abs(E).max() / bound)
            print(f" {k:.2f}   {out[0]:8.2f}   {out[1]:6.0f}%   {out[2]:7.2f}   {out[3]:6.0f}%   {out[4]:8.0f}%")
