import tempfile
from pathlib import Path
from zipfile import ZipFile
import coletar

name='kitsu_lut_20261220_170000_123.txt'
header=b'# inicio 17:00:00 enc=1920x1080 steady=off lut_live=2 temp_bateria=38.0C\n'
frame=(b'# video t=2.03 dt=2.03 cam=24.00 gl=24.00 envio=23.00 saida=7.00 visor=12.00 '
       b'rec_p95_ms=2.01 tela_p95_ms=1.20 fps=24 bps=100000000 codec=c2.mtk.hevc.encoder modo=LUT direta\n')
end=b'# fim 17:00:04 enc=1920x1080\n'
with tempfile.TemporaryDirectory() as temp:
    root=Path(temp)
    assert not coletar.save(root,name,header+frame)
    assert not coletar.save(root,name,frame+end)
    assert not coletar.save(root,'../'+name,header+frame+end)
    assert not coletar.save(root,'kitsu_probe_20261220_170000.txt',header+frame+end)
    assert coletar.save(root,name,header+frame+end)
    assert not coletar.save(root,name,header+frame+end)
    with ZipFile(next(root.glob('*.zip'))) as z:
        assert z.read(name)==header+frame+end
        assert b'23.00,7.00,12.00,2.01,1.20,24,100000000,c2.mtk.hevc.encoder,LUT direta' in z.read('taxas.csv')
assert 'LUT Qualidade · FP16' in coletar.table(header + frame.replace(b'LUT direta', 'LUT Qualidade · FP16'.encode()) + end)
print('PASS completed clips only, CSV, deduplication and path validation')
