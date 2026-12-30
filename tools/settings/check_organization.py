"""Static settings layout and update-package check. Does not exercise camera hardware."""
import pathlib, json, re, xml.etree.ElementTree as ET
root=pathlib.Path(__file__).resolve().parents[2]
main=root/'app/src/main'
ns='{http://schemas.android.com/apk/res/android}'
layout=ET.parse(main/'res/layout/controls.xml').getroot()
def byid(id):
    out=[e for e in layout.iter() if e.get(ns+'id','').split('/')[-1]==id]
    assert len(out)==1,(id,len(out))
    return out[0]
tools=byid('secFerr')
video=byid('secVideo')
for name in ['captureToolsPanel','spLive','tvLast']:
    assert byid(name) in list(tools.iter()),name
    assert byid(name) not in list(video.iter()),name
assert byid('sbBitrate') in list(video.iter())
code=(main/'java/com/example/procam/MainCameraSettings.kt').read_text()
guides=code.split('CameraSettings.GUIDES -> {',1)[1].split('CameraSettings.ASPECT ->',1)[0]
assert 'CompositionGrid.entries' in guides
for token in ['videoLutMode','SelfieMirror','20 Mbps','100 Mbps','spLive','flipWhileRecordingEnabled']:
    assert token not in guides,token
tools=code.split('internal fun MainActivity.refreshCaptureTools()',1)[1].split('internal fun MainActivity.openCameraSettings(',1)[0]
for token in ['SelfieMirror.labels','flipWhileRecordingEnabled','applyPreviewMirror','reconfigureCapture(true)']:
    assert token in tools,token
film=(main/'java/com/example/procam/FilmUi.kt').read_text()
assert 'film.videoLutMode.ordinal' not in film
assert 'VideoLutMode.entries' not in film
for token in ['"Qualidade LUT"','9 -> film.videoLutModes.indices','9 -> film.videoLutModes.indexOf(film.videoLutMode)',
              'val option = film.videoLutModes[i]','film.selectVideoLut(film.videoLutModes[i])']:
    assert token in film,token
cat=json.loads((main/'assets/kitsu_en.json').read_text())
for label in ['Qualidade LUT','Fluidez','Precisão','Frontal ↔ traseira durante o REC','Selfie (câmera frontal)','Virar gravando']:
    assert label in cat,label
print('PASS: unique controls in Tools/Video; composition-only Guides; LUT mode in Analog; localization keys present.')
