#!/usr/bin/env python3
"""Resume as medições do SteadyProbe a partir do logcat.

Sem computador na hora do teste (build de depuração): o app grava o arquivo sozinho durante a gravação, em
Download/KitsuProbe/kitsu_probe_AAAAMMDD_HHMMSS.txt. Passe o arquivo para o PC (cabo, Drive, mensageiro) e rode:
    python tools/steady/analisar_probe.py kitsu_probe_20261219_153000.txt
Alternativa com cabo (aceita também -v time):
    adb logcat -c
    adb logcat -s KitsuProbe > rodada_A.txt
Comparação (por exemplo 2.1 contra 2.2, ou visor 540x960 contra 432x768):
    python tools/steady/analisar_probe.py rodada_A.txt rodada_B.txt

Cada despejo traz p50/p95/p99/máximo em ms das últimas 128 amostras. O script agrega todos os despejos:
mediana dos p95 e o pior p99. Os limiares do diagnóstico são pontos de partida, não regras.
"""
import re
import statistics
import sys

STAGE = re.compile(r"KitsuProbe(?:\(\s*\d+\))?:\s+stage=(\w+) p50=([\d.]+) p95=([\d.]+) p99=([\d.]+) max=([\d.]+) n=(\d+)")
CONTEXT = re.compile(r"^#\s*(.*)$")
DUMP = re.compile(r"KitsuProbe(?:\(\s*\d+\))?:\s+dump (.*)")
ORDER = ["frame", "copy", "slot", "read", "apply", "visor", "enc", "encswap", "swap"]
LABEL = {
    "frame": "intervalo entre quadros", "copy": "enqueue completo (miniatura+PBO+cópia)", "slot": "cópia do quadro inteiro",
    "read": "cerca + mapeamento", "apply": "passo visual (Rust)", "visor": "desenho do visor (fila)",
    "enc": "passada do encoder", "encswap": "troca de buffer do encoder", "swap": "troca de buffer do visor",
}


def parse(path):
    stages, dumps, misses, context, dump_us = {}, [], [], [], []
    with open(path, encoding="utf-8", errors="replace") as f:
        for line in f:
            c = CONTEXT.match(line.strip())
            if c:
                context.append(c.group(1))
                continue
            m = DUMP.search(line)
            if m:
                tag = m.group(1)
                dumps.append(tag)
                mm = re.search(r"misses=(\d+)", tag)
                if mm:
                    misses.append(int(mm.group(1)))
                du = re.search(r"dump_us=(\d+)", tag)
                if du:
                    dump_us.append(int(du.group(1)))
                continue
            m = STAGE.search(line)
            if m:
                name = m.group(1)
                p50, p95, p99, mx = (float(m.group(i)) for i in (2, 3, 4, 5))
                stages.setdefault(name, []).append((p50, p95, p99, mx))
    agg = {}
    for name, rows in stages.items():
        agg[name] = {
            "p50": statistics.median(r[0] for r in rows),
            "p95": statistics.median(r[1] for r in rows),
            "p99": max(r[2] for r in rows),
            "max": max(r[3] for r in rows),
            "dumps": len(rows),
        }
    levels = [int(m.group(1)) for d in dumps if (m := re.search(r"visor=(\d)/", d))]
    return agg, {"dumps": len(dumps), "misses": (misses[-1] - misses[0]) if len(misses) > 1 else 0,
                 "levels": levels, "context": context, "dump_us": dump_us}


def diagnose(a, meta):
    out = []
    g = lambda s, k="p95": a.get(s, {}).get(k)
    if g("frame") and g("frame") > 40:
        out.append(f"Cadência: p95 do intervalo é {g('frame'):.1f} ms (meta até 40 ms a 30 fps).")
    if g("swap") and g("swap") > 8:
        out.append(f"Visor esperando buffer (swap p95 {g('swap'):.1f} ms): consumo do visor atrasado. Teste um degrau menor do visor.")
    if g("encswap") and g("encswap") > 8:
        out.append(f"Encoder sem espaço de entrada (encSwap p95 {g('encswap'):.1f} ms): codificação atrasada. Teste bitrate ou resolução menores.")
    if g("copy") and g("copy") > 5:
        sl = g("slot") or 0
        out.append(f"Enqueue caro (p95 {g('copy'):.1f} ms, cópia do quadro {sl:.1f} ms): a cópia em resolução cheia é candidata.")
    if g("apply") and g("apply") > 6:
        out.append(f"CPU do passo visual alta (p95 {g('apply'):.1f} ms). Compare com o benchmark do Rust.")
    if g("read") and g("read") > 2:
        out.append(f"Leitura da miniatura espera a GPU (p95 {g('read'):.1f} ms).")
    if meta.get("dump_us") and max(meta["dump_us"]) > 2000:
        out.append(f"Um despejo da medição custou {max(meta['dump_us'])} µs na thread de vídeo (esperado: algumas dezenas).")
    temps = [float(t) for c in meta.get("context", []) for t in re.findall(r"temp_bateria=([\d.]+)C", c)]
    if len(temps) >= 2 and temps[-1] - temps[0] >= 3:
        out.append(f"A bateria esquentou {temps[-1] - temps[0]:.1f} °C durante a gravação ({temps[0]:.1f} → {temps[-1]:.1f}). Resultados podem refletir limitação térmica.")
    if meta["misses"] > 0:
        out.append(f"{meta['misses']} leituras atrasadas no período (contador PBO).")
    if meta["levels"] and max(meta["levels"]) > min(meta["levels"]):
        out.append("O degrau do visor mudou durante o teste: a carga passou do limite em algum momento.")
    return out or ["Nenhum limiar excedido."]


def table(a):
    print(f"{'etapa':<10}{'p50':>8}{'p95':>8}{'p99':>8}{'máx':>8}  descrição")
    for s in ORDER:
        if s in a:
            r = a[s]
            print(f"{s:<10}{r['p50']:>8.2f}{r['p95']:>8.2f}{r['p99']:>8.2f}{r['max']:>8.2f}  {LABEL[s]}")


def compare(a, b):
    print(f"{'etapa':<10}{'p95 A':>9}{'p95 B':>9}{'variação':>10}")
    for s in ORDER:
        if s in a and s in b:
            x, y = a[s]["p95"], b[s]["p95"]
            d = (y - x) / x * 100 if x else float("nan")
            print(f"{s:<10}{x:>9.2f}{y:>9.2f}{d:>9.0f}%")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    a, ma = parse(sys.argv[1])
    if not a:
        sys.exit("Nenhuma linha KitsuProbe encontrada. Grave com o Steady ligado por pelo menos 10 s.")
    print(f"Rodada A: {ma['dumps']} despejos")
    for c in ma["context"]:
        print("  #", c)
    print()
    table(a)
    print("\nDiagnóstico:")
    for line in diagnose(a, ma):
        print(" -", line)
    if len(sys.argv) > 2:
        b, mb = parse(sys.argv[2])
        print(f"\nRodada B: {mb['dumps']} despejos")
        for c in mb["context"]:
            print("  #", c)
        print()
        table(b)
        print("\nDiagnóstico:")
        for line in diagnose(b, mb):
            print(" -", line)
        print("\nComparação (p95, ms):")
        compare(a, b)
