"""Check the frozen internal APK assets, including both mandatory font licences."""
from hashlib import sha256
import json
from pathlib import Path
import sys
from zipfile import ZipFile

from inspect_research_apk import inspect

ROOT = Path(__file__).resolve().parents[1]
PAIR = ROOT/'research/data/processed/stage2-defence-freeze-20261214'
PINS = {
    'manifest.json':'849da0eff3f3bc111d3de958d0dc6a5896e5af67922d58ae896dad130e2a7d7f',
    'dictionary.sqlite':'371bd3f1e01b97f441f29ec746a3b55aed4288e3f5c0a37a42ae9ca949ec3f3a',
}


def verify(path):
    report,_ = inspect(path)
    assets = {}
    with ZipFile(path) as archive:
        actual = [n for n in archive.namelist() if n.startswith('assets/') and not n.endswith('/')]
        fonts = {'assets/font-licenses/'+font+'-OFL.txt' for font in ('Arsenal','Literata')}
        expected = fonts | {'assets/dictionary-research/'+name for name in PINS}
        if sorted(actual)!=sorted(expected):
            raise ValueError('Unexpected defence APK inventory')
        for name in sorted(actual):
            payload = archive.read(name)
            if name in fonts:
                original = (ROOT/'app/src/main'/name).read_bytes()
                if payload.replace(b'\r\n',b'\n')!=original.replace(b'\r\n',b'\n'):
                    raise ValueError('Font licence mismatch')
            else:
                key = Path(name).name
                if sha256(payload).hexdigest()!=PINS[key] or payload!=(PAIR/key).read_bytes():
                    raise ValueError('Dictionary mismatch')
            assets[name] = dict(bytes=len(payload),sha256=sha256(payload).hexdigest())
    return dict(apk_bytes=report['apk_bytes'],assets=assets)


if __name__=='__main__':
    print(json.dumps(verify(Path(sys.argv[1])),indent=2))
