#!/usr/bin/env python3
"""Analyze exported Kitsu GLSL using your locally installed Arm Mali Offline Compiler."""
import argparse, csv, json, re, shutil, subprocess, sys
from pathlib import Path

p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--compiler",default="malioc",help="Path to malioc/malioc.exe or name on PATH")
p.add_argument("--core",default="Mali-G52")
p.add_argument("--shaders",type=Path,default=Path(__file__).resolve().parent/"shaders")
p.add_argument("--out",type=Path,default=Path("relatorios_mali"))
p.add_argument("--all",action="store_true",help="All exported stages (hundreds of reports)")
p.add_argument("--filter",help="Regex on shader filename, overriding default comparison list")
args=p.parse_args()
exe=shutil.which(args.compiler)
if not exe:
    sys.exit("Mali Offline Compiler não encontrado. Instale Arm Performance Studio e informe --compiler CAMINHO.")
if not args.shaders.is_dir():
    sys.exit("Pasta de shaders não encontrada. Informe --shaders ou extraia o pacote Mali.")
files=sorted(f for f in args.shaders.iterdir() if f.suffix in (".frag",".vert",".comp"))
def representative(f):
    n=f.stem
    if f.suffix==".comp" or n in ("glow_external_True","glow_external_False","clarity_external_True","clarity_external_False","shared_frame_copy","bake_33","bake_49"):
        return f.suffix!=".vert" or n=="shared_frame_copy"
    if n=="full_external_True_lite_False_live_False":return f.suffix==".frag"
    if f.suffix==".vert":return n.startswith("volume_external_True_Q_True_lens_False_frame_False_optics_True_detail_True_grain_True_mixed_True")
    return (n.startswith(("direct_external_True_","volume_external_True_")) and
            "lens_False_frame_False" in n and "grain_True" in n and
            (("Q_False" in n and "optics_False_detail_False" in n) or
             ("Q_True" in n and ("optics_True_detail_True" in n or "optics_False_detail_False" in n))))
if args.filter:
    pattern=re.compile(args.filter,re.I);files=[f for f in files if pattern.search(f.name)]
elif not args.all:files=[f for f in files if representative(f)]
if not files:sys.exit("Nenhum shader encontrado.")
args.out.mkdir(parents=True,exist_ok=True)
# Preserve the complete unmodified output from the tool; CSV is an index, not a benchmark.
rows=[]
for f in files:
    cmd=[exe,"--opengles","--core",args.core,str(f.resolve())]
    run=subprocess.run(cmd,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,encoding="utf-8",errors="replace")
    log=run.stdout
    dest=args.out/(f.name+".txt")
    dest.write_text(log,encoding="utf-8")
    def metric(pattern):
        m=re.search(pattern,log,re.I|re.M)
        return m.group(1).strip() if m else ""
    rows.append(dict(shader=f.name,core=args.core,exit_code=run.returncode,
                     bound=metric(r"^\s*Bound\s*:?\s*(.+)$"),
                     work_registers=metric(r"^\s*Work registers\s*:?\s*(\d+)"),
                     spilling=metric(r"^\s*Stack spilling\s*:?\s*(.+)$"),
                     report=dest.name))
    print(f"[{run.returncode}] {f.name}")
with (args.out/"indice.csv").open("w",newline="",encoding="utf-8-sig") as out:
    writer=csv.DictWriter(out,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
(args.out/"execucao.json").write_text(json.dumps({"compiler":exe,"core":args.core,"count":len(rows)},indent=2),encoding="utf-8")
bad=sum(r["exit_code"]!=0 for r in rows)
print(f"{len(rows)-bad}/{len(rows)} compilaram; {bad} retornaram erro. Relatórios: {args.out.resolve()}")
# Optional OES compute errors are useful results, not proof all shaders failed.
sys.exit(1 if bad else 0)
