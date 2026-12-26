#!/usr/bin/env python3
"""Build schema-1 GitHub metadata from a real, verified APK. No keys or tokens needed."""
import argparse
import hashlib
import json
import pathlib
import re
import subprocess

p=argparse.ArgumentParser()
p.add_argument("apk",type=pathlib.Path)
p.add_argument("--build-tools",required=True,type=pathlib.Path)
p.add_argument("--channel",choices=("test","stable"),required=True)
p.add_argument("--output",required=True,type=pathlib.Path)
a=p.parse_args()
if not re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9._-]{0,119}\.apk',a.apk.name):
    raise SystemExit("Invalid APK filename")
def run(tool,*args):
    return subprocess.check_output([str(a.build_tools/tool),*map(str,args)],text=True)
badging=run("aapt","dump","badging",a.apk)
m=re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",badging)
if not m: raise SystemExit("Unable to read APK metadata")
package,code,version=m.groups()
base="io.github.feliperosa35_create.kitsu"
expected={base+".paperlab.filme",base+".paperlab.filme.updater"} if a.channel=="test" else {base}
if package not in expected: raise SystemExit("APK package does not match requested channel")
if not re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9._-]{0,119}',version): raise SystemExit("Invalid version name")
verified=run("apksigner","verify","--verbose","--print-certs",a.apk)
certs=re.findall(r"Signer #\d+ certificate SHA-256 digest:\s*([a-fA-F0-9]{64})",verified)
if len(certs)!=1: raise SystemExit("Expected one verified signing certificate")
if a.channel=="stable" and "CN=Android Debug" in verified: raise SystemExit("Debug key cannot publish a stable release")
run("zipalign","-c","-P","16","4",a.apk)
data={"schema":1,"applicationId":package,"versionCode":int(code),"versionName":version,"apk":a.apk.name,
      "sha256":hashlib.sha256(a.apk.read_bytes()).hexdigest(),"signerSha256":certs[0].lower()}
a.output.write_text(json.dumps(data,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
print(f"Manifest ready: {a.output}")
