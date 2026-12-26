"""Create tiny MP4s for KLogMp4 parser tests. Requires FFmpeg and FFprobe."""
import json
import subprocess
import sys
from pathlib import Path

def generate(folder):
    folder.mkdir(exist_ok=True, parents=True)
    for name, codec, values in [
        ('avc', '264', ('tv','bt709','bt709','bt709')),
        ('hevc','265', ('tv','bt709','bt709','bt709')),
        ('full','264', ('pc','bt709','bt709','bt709')),
        ('other','264',('tv','smpte170m','smpte170m','smpte170m')),
        ('hdr','265', ('tv','bt2020nc','bt2020','smpte2084')),
        ('absent','264',None),
    ]:
        path = folder/(name+'.mp4')
        fields=('color_range','color_space','color_primaries','color_transfer')
        options=[]
        if values:
            rng,space,prim,trc=values
            options += ['-vf',f'setparams=range={rng}:colorspace={space}:color_primaries={prim}:color_trc={trc}']
            for key,val in zip(('-color_range','-colorspace','-color_primaries','-color_trc'),values):
                options += [key,val]
        if codec=='265':
            options+=['-x265-params','pools=2:log-level=error','-tag:v','hvc1']
        if name=='avc': options+=['-movflags','+faststart']
        subprocess.run(['ffmpeg','-loglevel','error','-y','-f','lavfi','-i',
                        'color=c=gray:s=160x96:r=24:d=0.25','-c:v','libx'+codec]+options+[path],check=True)
        stream=json.loads(subprocess.check_output(['ffprobe','-v','error','-select_streams','v:0',
                        '-show_streams','-of','json',path]))['streams'][0]
        reported=tuple(stream.get(field) for field in fields)
        print(name,reported)
        if values: assert reported==values
    (folder/'broken.mp4').write_bytes(bytes.fromhex("000000016d6f6f76ffffffffffffffff"))
if __name__=='__main__':
    generate(Path(sys.argv[1]))
