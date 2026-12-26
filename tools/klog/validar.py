"""Mede a parte central de um clipe de cartão cinza. Usa Python 3, FFmpeg e FFprobe."""
import argparse
import json
import math
from pathlib import Path
import shutil
import statistics
import subprocess


def klog(x):
    x = max(0.0, min(1.0, x))
    d = 5 / 9 + math.log(1.016 / .036)
    return (x / .036 if x <= .02 else 5 / 9 + math.log((x + .016) / .036)) / d


def executar(cmd):
    p = subprocess.run(cmd, capture_output=True)
    if p.returncode:
        raise SystemExit(p.stderr.decode(errors="replace"))
    return p.stdout


def medir(arquivo, inicio, faixa, ev):
    info = json.loads(executar(["ffprobe", "-v", "error", "-select_streams", "v:0",
                               "-show_streams", "-of", "json", str(arquivo)]))
    if not info["streams"]:
        raise SystemExit("Nenhum vídeo no arquivo.")
    s = info["streams"][0]
    if s.get("pix_fmt") not in ("yuv420p", "yuvj420p", "yuv422p", "yuv444p", "nv12"):
        raise SystemExit("Use um MP4 YUV de 8 bits, sem conversões posteriores.")
    campo = s.get("color_range", "indefinida")
    print(f'{s["codec_name"]}  {s["width"]}x{s["height"]}  {s["pix_fmt"]}  faixa {campo}')
    fields = (("color_range", "faixa", {"tv"}), ("color_primaries", "primárias", {"bt709"}),
              ("color_space", "matriz", {"bt709"}), ("color_transfer", "transferência", {"bt709", "smpte170m"}))
    issues, missing = [], []
    for key, label, accepted in fields:
        value = s.get(key)
        if value in (None, "unknown", "unspecified"):
            missing.append(label)
        elif value not in accepted:
            issues.append(label)
    print("  |  ".join(f"{label} {s.get(key, 'ausente')}" for key, label, _ in fields[1:]))
    if issues:
        print("Marcação divergente em " + ", ".join(issues))
    if missing:
        print("Marcação inconclusiva em " + ", ".join(missing))
    if not issues and not missing:
        print("Marcação compatível com faixa limitada, BT.709 e SDR.")
    # Extrai o plano Y original, sem conversão RGB ou expansão da faixa de vídeo.
    buffer = executar(["ffmpeg", "-v", "error", "-nostdin", "-ss", str(inicio),
                      "-noautorotate", "-i", str(arquivo), "-map", "0:v:0", "-t", "1",
                      "-vf", "crop=64:64,extractplanes=y", "-fps_mode", "passthrough",
                      "-pix_fmt", "gray", "-f", "rawvideo", "-"])
    if not buffer or len(buffer) % 4096:
        raise SystemExit("Sem quadros completos. Confira o início escolhido.")
    amostras = [statistics.median(buffer[i:i+4096]) for i in range(0, len(buffer), 4096)]
    y = statistics.median(amostras)
    print(f'{len(amostras)} quadros  |  mediana Y = {y:.1f}  |  mínimo {min(amostras):.1f}  |  máximo {max(amostras):.1f}')
    entradas = {"limitada": (16, 219), "completa": (0, 255)}
    if faixa == "auto":
        faixa = {"tv": "limitada", "pc": "completa"}.get(campo)
    if not faixa:
        print("Faixa não sinalizada. As duas leituras são hipóteses.")
    alvo = klog(.09 * 2 ** ev)
    for nome, (base, escala) in entradas.items():
        if faixa and faixa != nome:
            continue
        sinal = (y - base) / escala
        esperado = base + escala * alvo
        print(f'{nome}  |  sinal {100*sinal:.2f}%  |  alvo {100*alvo:.2f}%  |  Y ideal {esperado:.2f}  |  desvio {y-esperado:+.2f} níveis')
    print("O alvo supõe exposição de referência, ajuste de cinza zerado e cartão neutro uniforme.")
    return y


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("video", type=Path)
    p.add_argument("--inicio", type=float, default=0, help="instante inicial em segundos")
    p.add_argument("--ev", type=float, default=0, help="exposição relativa ao cartão de referência")
    p.add_argument("--faixa", choices=["auto", "limitada", "completa"], default="auto")
    args = p.parse_args()
    if not args.video.is_file() or args.inicio < 0 or not -12 <= args.ev <= 6:
        p.error("Confira o arquivo, o tempo inicial e a exposição.")
    if not all(shutil.which(t) for t in ["ffmpeg", "ffprobe"]):
        p.error("Instale FFmpeg e FFprobe e coloque ambos no PATH.")
    medir(args.video.resolve(), args.inicio, args.faixa, args.ev)
