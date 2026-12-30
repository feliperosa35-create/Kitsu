#!/usr/bin/env python3
"""Run the real installed malioc on paired Kitsu Beta 3 shaders. Python 3 only."""
import argparse, csv, json, re, shutil, subprocess, sys, zipfile
from pathlib import Path

p=argparse.ArgumentParser(description=__doc__)
p.add_argument("--compiler",default="malioc",help="malioc.exe in PATH or executable path")
p.add_argument("--core",default="Mali-G52")
p.add_argument("--shaders",type=Path,default=Path(__file__).resolve().parent/"shaders")
p.add_argument("--out",type=Path,default=Path("relatorios_mali_beta3"))
p.add_argument("--all",action="store_true",help="Analyze all pairs (default)")
p.add_argument("--filter",help="Optional regex on shader file names")
p.add_argument("--previous",type=Path,help="Optional Beta 2 relatorios_mali.zip: additional original reference")
args=p.parse_args()
def parse(log):
    result={}
    for k,pattern in {
        "registers":r"^\s*Work registers:\s*(\d+)",
        "occupancy":r"^\s*Work registers:.*?at\s+(\d+)% occupancy",
        "fp16":r"^\s*16-bit arithmetic:\s*(\d+)%",
        "stack_use":r"^\s*Stack use:\s*(\w+)",
        "stack_size":r"^\s*Stack size:\s*(\d+)",
    }.items():
        m=re.search(pattern,log,re.M|re.I)
        result[k]=m[1] if m else ""
    for prefix,title in (("total","Total instruction cycles"),("shortest","Shortest path cycles"),("longest","Longest path cycles")):
        m=re.search(r"^\s*"+title+r":\s*(.+)$",log,re.M|re.I)
        result[prefix+"_bound"]=""
        for k in ("A","LS","V","T"):result[prefix+"_"+k]=""
        if m:
            values=m[1].strip().split()
            # Fragment reports contain V. Vertex/compute reports contain A, LS, T.
            n=4 if re.search(r"\bA\s+LS\s+V\s+T\s+Bound",log) else 3
            for k,v in zip(("A","LS","V","T") if n==4 else ("A","LS","T"),values[:n]):result[prefix+"_"+k]=v
            result[prefix+"_bound"]=" ".join(values[n:])
    return result

exe=shutil.which(args.compiler)
if not exe:sys.exit("Mali Offline Compiler não encontrado. Use --compiler CAMINHO ou configure o PATH.")
pairs=list(csv.DictReader((args.shaders/"pares.csv").open(encoding="utf-8-sig")))
files=sorted(f for f in args.shaders.iterdir() if f.suffix in (".frag",".vert",".comp"))
if args.filter:
    pattern=re.compile(args.filter,re.I);files=[f for f in files if pattern.search(f.name)]
if not files:sys.exit("Nenhum shader encontrado.")
args.out.mkdir(parents=True,exist_ok=True)
rows=[]
for f in files:
    run=subprocess.run([exe,"--opengles","--core",args.core,str(f.resolve())],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,encoding="utf-8",errors="replace")
    report=f.name+".txt"
    (args.out/report).write_text(run.stdout,encoding="utf-8")
    rows.append({"shader":f.name,"core":args.core,"exit_code":run.returncode,**parse(run.stdout),"report":report})
    print(f"[{run.returncode}] {f.name}",flush=True)
def save(name,rows):
    if not rows:return
    with (args.out/name).open("w",newline="",encoding="utf-8-sig") as out:
        writer=csv.DictWriter(out,fieldnames=list(rows[0]));writer.writeheader();writer.writerows(rows)
save("indice.csv",rows)
by_name={r["shader"]:r for r in rows if r["exit_code"]==0}
prior={}
if args.previous:
    with zipfile.ZipFile(args.previous) as z:
        for name in z.namelist():
            if name.endswith(".frag.txt"):
                prior[Path(name).name]=parse(z.read(name).decode("utf-8-sig",errors="replace"))
def longest(m):
    vals=[]
    for k in "A LS V T".split():
        try:vals.append(float(m.get("longest_"+k,"")))
        except (TypeError,ValueError):pass
    return max(vals) if vals else None
def pct(old,new):
    try:
        old=float(old);new=float(new)
        return round((old-new)/old*100,2) if old>0 else ""
    except (TypeError,ValueError):return ""
def tf(x):return x.lower().capitalize()
comparisons=[]
for r in pairs:
    ref,sp,fp=[by_name.get(r[x]) for x in ("reference","specialized","fp16")]
    if not all((ref,sp,fp)):continue
    old_name=f'{"volume" if r["volume"]=="true" else "direct"}_external_{tf(r["external"])}_Q_{tf(r["quality"])}_lens_{tf(r["lens"])}_frame_{str(r["frame"]!="0")}_optics_{tf(r["optical"])}_detail_{tf(r["detail"])}_grain_{tf(r["grain"])}_mixed_True.frag.txt'
    b2=prior.get(old_name,{})
    row={"scenario":r["scenario"],"external":r["external"],"volume":r["volume"],"reference_beta2":old_name}
    for label,m in (("beta2",b2),("ref",ref),("spec",sp),("fp16",fp)):
        for k in ("registers","occupancy","fp16","stack_use","stack_size","total_A","total_LS","total_V","total_T","longest_A","longest_LS","longest_V","longest_T","longest_bound"):
            row[label+"_"+k]=m.get(k,"")
        row[label+"_limiting_cycles"]=longest(m)
    row["spec_reduction_longest_max_pct"]=pct(longest(ref),longest(sp))
    row["fp16_reduction_longest_max_pct"]=pct(longest(sp),longest(fp))
    row["spec_reduction_vs_beta2_pct"]=pct(longest(b2),longest(sp))
    comparisons.append(row)
save("comparativo.csv",comparisons)
(args.out/"execucao.json").write_text(json.dumps({"compiler":exe,"core":args.core,"count":len(rows),"matched_pairs":len(comparisons),"previous":bool(args.previous)},indent=2),encoding="utf-8")
bad=sum(r["exit_code"]!=0 for r in rows)
print(f"{len(rows)-bad}/{len(rows)} compilaram; {bad} retornaram erro; {len(comparisons)} trios comparados. Relatórios: {args.out.resolve()}")
sys.exit(1 if bad else 0)
