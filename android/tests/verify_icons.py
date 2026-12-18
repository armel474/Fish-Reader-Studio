"""Check the Android resources used by the launcher, notification and overlay."""
from pathlib import Path
import xml.etree.ElementTree as ET

src = Path(__file__).resolve().parents[1] / 'app/src'
res = src / 'main/res'
attr = '{http://schemas.android.com/apk/res/android}'
manifest = ET.parse(src / 'main/AndroidManifest.xml').find('application')
for variant in ('main', 'debug'):
    name = ET.parse(src / variant / 'res/values/strings.xml').find("string[@name='app_name']")
    assert name.text == 'Vespr Vox'
for key, icon in [('icon', 'ic_launcher'), ('roundIcon', 'ic_launcher_round')]:
    assert manifest.get(attr + key) == '@drawable/' + icon
    for folder in ('drawable', 'drawable-v33'):
        adaptive = ET.parse(res / folder / (icon + '.xml'))
        assert adaptive.find('background').get(attr + 'drawable') == '@color/ic_launcher_background'
        assert adaptive.find('foreground').get(attr + 'drawable') == '@drawable/ic_launcher_foreground'
        if folder.endswith('v33'):
            assert adaptive.find('monochrome').get(attr + 'drawable') == '@drawable/ic_launcher_monochrome'

def read_vector(name):
    return ET.parse(res / 'drawable' / ('ic_' + name + '.xml')).getroot()

def paths(vector):
    return [p.get(attr + 'pathData') for p in vector.iter('path')]

mark = paths(read_vector('vespr'))
for variant in ('launcher_foreground', 'launcher_monochrome'):
    assert paths(read_vector(variant)) == mark
for file in sorted((res / 'drawable').glob('ic_*.xml')):
    v = ET.parse(file).getroot()
    if v.tag != 'vector':
        continue
    assert v.get(attr + 'width') == v.get(attr + 'height'), file
    assert v.get(attr + 'viewportWidth') == v.get(attr + 'viewportHeight'), file
    assert paths(v) and all(paths(v)), file
    for path in v.iter('path'):
        assert path.get(attr + 'strokeLineJoin') == path.get(attr + 'strokeLineCap') == 'round', file
        if v.get(attr + 'width') == '24dp':
            assert 2 <= float(path.get(attr + 'strokeWidth')) <= 2.5, file
print('Launcher variants, brand and vector proportions verified')
