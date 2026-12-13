"""Compile two standalone client JARs. No game or Workshop files are changed."""
from pathlib import Path
from datetime import datetime
import argparse, hashlib, json, os, re, subprocess, zipfile

MODULES = {'vpisolight': 'VPIsometricLighting', 'vpiso3d': 'VPIsometric3D'}
MODEL_ONLY = {'RotationDeviceText', 'VisibilityTemporal'}

def sha(p):
    return hashlib.sha256(p.read_bytes()).hexdigest().upper()

def tree(p):
    return {f.relative_to(p).as_posix():sha(f) for f in sorted(p.rglob('*')) if f.is_file()}

def save(p, obj):
    p.write_text(json.dumps(obj,ensure_ascii=False,indent=2)+'\n',encoding='utf8')

def require(value, message):
    if not value: raise ValueError(str(message))

def compile_pair(root,out,game,vp,zb,ecj):
    out.mkdir(parents=True,exist_ok=False)
    gamejar=game/'projectzomboid.jar'
    for f in [gamejar,vp,zb,ecj]: require(f.is_file(),f)
    main=(root/'src/vpiso/Main.java').read_text('utf8')
    version=re.search(r'String VERSION = "([^"\n]+)"',main)[1]
    require(sha(vp).lower() in main, 'This source does not support that Viewpoint build')
    sources=sorted((root/'src').rglob('*.java'))
    owners={f.stem:('vpiso3d' if f.stem in MODEL_ONLY else f.parent.name) for f in sources if f.stem!='Main' or f.parent.name=='vpiso'}
    require(len(sources)==len(owners)+2 and all(v in ('vpiso',*MODULES) for v in owners.values()),'unexpected source layout')
    save(out/'ownership.json',owners)
    def run(name,cmd):
        with (out/(name+'.log')).open('wb') as log:
            rc=subprocess.run([str(x) for x in cmd],cwd=out,stdout=log,stderr=subprocess.STDOUT).returncode
        require(rc==0, str(out/(name+'.log')))
    def compile_java(name,files,cp):
        run(name,['java','-XX:ActiveProcessorCount=3','-Xmx1g','-jar',ecj,'--release','17','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-d',out/name,*files])
    stubs=sorted(f for f in (root/'compile-stubs').rglob('*.java') if f.name not in {'TextureDraw.java','IsoObject.java'})
    compile_java('stubs',stubs,[gamejar]);stats={}; classes={}
    for pkg,mid in MODULES.items():
        files=[f for f in sources if f.parent.name==pkg or (f.parent.name=='vpiso' and owners[f.stem] in ('vpiso',pkg))]
        compile_java(pkg,files,[out/'stubs',vp,zb,gamejar,game]); jar=out/(mid+'.jar')
        run('jar-'+pkg,['jar','--create','--file',jar,'--date=2026-12-12T00:00:00Z','-C',out/pkg,'.'])
        with zipfile.ZipFile(jar) as z:
            entries={n:z.read(n) for n in z.namelist() if not n.endswith('/') and n!='META-INF/MANIFEST.MF'}
            require(all(n.startswith(('vpiso/',pkg+'/')) and n.endswith('.class') and v[:4]==b'\xca\xfe\xba\xbe' and v[6:8]==b'\0=' for n,v in entries.items()),'unexpected output')
            require(version.encode() in entries[pkg+'/Main.class'] and version.encode() in entries['vpiso/Main.class'], 'version mismatch')
        classes[pkg]=tree(out/pkg)
        stats[pkg]=dict(sha=sha(jar),bytes=jar.stat().st_size,java=len(files),classes=len(entries),patches=sum('/Patch_' in n for n in entries))
    a,b=classes.values(); shared={k:a[k] for k in sorted(a.keys() & b.keys())}
    require(shared and all(b[k]==v for k,v in shared.items()), 'shared classes differ')
    save(out/'shared.json',shared)
    info=dict(version=version,stats=stats,common=len(shared),commonPatches=sum('/Patch_' in n for n in shared),sources=tree(root/'src'),stubs=tree(root/'compile-stubs'),gameSHA256=sha(gamejar),viewpointSHA256=sha(vp),zombieBuddySHA256=sha(zb),ecj=sha(ecj),installed=False)
    save(out/'manifest.json',info);return info

if __name__=='__main__':
    ap=argparse.ArgumentParser();ap.add_argument('game',type=Path);ap.add_argument('vp',type=Path);ap.add_argument('zb',type=Path)
    ap.add_argument('ecj',type=Path)
    a=ap.parse_args();root=Path(__file__).resolve().parents[1]; out=root/'build'/('pair-'+datetime.now().strftime('%Y%m%d-%H%M%S-%f'))
    print(out.name,flush=True);print(compile_pair(root,out,a.game.resolve(),a.vp.resolve(),a.zb.resolve(),a.ecj.resolve())['stats'])
