#!/usr/bin/env python3
"""Rebuild the offline x86 guest from explicitly pinned, checksum-verified artifacts.

Normal builds use sandbox-sources.json only. --create-lock is a maintainer operation
using the already downloaded Alpine indexes in --cache, never part of an APK build.
No package install script is executed on the build host.
"""
import argparse, concurrent.futures, copy, gzip, hashlib, io, json, pathlib, re, stat, subprocess, tarfile, urllib.request

HERE = pathlib.Path(__file__).resolve().parent
BASE = 'https://dl-cdn.alpinelinux.org/alpine/v3.22'
REV = '3d290f2fcdde31e41a70374fc87fc6ba19bc6849'

def sha(data): return hashlib.sha256(data).hexdigest()

def fetch(url, path, digest=None):
    if path.exists():
        data = path.read_bytes()
        if digest is None or sha(data) == digest: return data
    with urllib.request.urlopen(url, timeout=90) as response:
        data = response.read(160 * 1024 * 1024 + 1)
    if len(data) > 160 * 1024 * 1024: raise ValueError('Artifact exceeds limit: ' + path.name)
    if digest and sha(data) != digest: raise ValueError('Checksum mismatch: ' + path.name)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return data

def create_lock(cache):
    packages, providers = {}, {}
    for repo in ('main', 'community'):
        with tarfile.open(cache / ('index-' + repo + '.tar.gz')) as archive:
            index = archive.extractfile('APKINDEX').read().decode('utf-8')
        for block in index.split('\n\n'):
            row = dict(line.split(':', 1) for line in block.splitlines() if ':' in line)
            if 'P' not in row: continue
            row['repo'] = repo
            packages.setdefault(row['P'], row)
            for provided in row.get('p', '').split(): providers.setdefault(provided.split('=')[0], row['P'])
    providers['/bin/sh'] = 'busybox'
    chosen = {}
    def add(dep):
        dep = re.split(r'[<>=~]', dep)[0]
        if dep.startswith('!'): return
        name = dep if dep in packages else providers.get(dep)
        if name is None: raise ValueError('Unresolved dependency: ' + dep)
        if name in chosen: return
        row = packages[name]; chosen[name] = row
        for child in row.get('D', '').split(): add(child)
    for name in ('busybox', 'python3', 'nodejs'): add(name)
    artifacts = [
        {'name':'v86.tgz', 'url':'https://registry.npmjs.org/v86/-/v86-0.5.494.tgz'},
        {'name':'wabt.tgz', 'url':'https://registry.npmjs.org/wabt/-/wabt-1.0.39.tgz',
         'sha256':'a10d4f4b15b91de8ab2ccb4700ef12185736f0bc96ee809e53ab17f7ea743fd2', 'build_tool':True},
        {'name':'kernel.bin', 'url':'https://i.copy.sh/buildroot-bzimage68.bin', 'sha256':'507a759c70ab7a490a233be454d0b5b88bc667956a410b531cb4edc091e2eb1c'},
        {'name':'seabios.bin', 'url':f'https://raw.githubusercontent.com/copy/v86/{REV}/bios/seabios.bin'},
        {'name':'vgabios.bin', 'url':f'https://raw.githubusercontent.com/copy/v86/{REV}/bios/vgabios.bin'},
        {'name':'bios-source-build.txt', 'url':f'https://raw.githubusercontent.com/copy/v86/{REV}/bios/fetch-and-build-seabios.sh'},
        {'name':'bios-source-config.txt', 'url':f'https://raw.githubusercontent.com/copy/v86/{REV}/bios/seabios.config'},
        {'name':'bios-license.txt', 'url':f'https://raw.githubusercontent.com/copy/v86/{REV}/bios/COPYING.LESSER'},
    ]
    for name, row in sorted(chosen.items()):
        filename = name + '-' + row['V'] + '.apk'
        artifacts.append({'name':filename, 'url':BASE+'/'+row['repo']+'/x86/'+filename,
                          'package':name, 'version':row['V'], 'license':row.get('L',''),
                          'source':'https://gitlab.alpinelinux.org/alpine/aports/-/tree/'+row['c']+'/'+row['repo']+'/'+row.get('o',name)})
    license_ids=set()
    for row in chosen.values():
        license_ids.update(re.findall(r'[A-Za-z0-9][A-Za-z0-9.+-]*',row.get('L','')))
    license_ids.difference_update({'AND','OR','Public-Domain'})
    license_ids.add('LGPL-3.0-only')
    for license_id in sorted(license_ids):
        artifacts.append({'name':'license-'+license_id+'.txt',
                          'url':'https://raw.githubusercontent.com/spdx/license-list-data/v3.27.0/text/'+license_id+'.txt'})
    def one(item):
        data = fetch(item['url'], cache/item['name'], item.get('sha256'))
        item['sha256'] = sha(data); item['bytes'] = len(data)
        print('Pinned', item['name'], len(data), flush=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool: list(pool.map(one, artifacts))
    return {'format':1, 'architecture':'x86', 'alpine':'3.22', 'v86_revision':REV, 'artifacts':artifacts}

def rebuild(lock, cache, output):
    output.mkdir(parents=True, exist_ok=True)
    def one(item): return item, fetch(item['url'], cache/item['name'], item['sha256'])
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool: downloads = list(pool.map(one, lock['artifacts']))
    entries = {}
    for item, data in downloads:
        name = item['name']
        if name == 'wabt.tgz':
            with tarfile.open(fileobj=io.BytesIO(data),mode='r:gz') as archive:
                tool_dir=cache/'wabt';tool_dir.mkdir(exist_ok=True)
                for source in ('index.js','LICENSE','package.json'):
                    (tool_dir/source).write_bytes(archive.extractfile('package/'+source).read())
                (tool_dir/'wasm-objdump.cjs').write_bytes(archive.extractfile('package/bin/wasm-objdump').read())
        elif name == 'v86.tgz':
            with tarfile.open(fileobj=io.BytesIO(data), mode='r:gz') as archive:
                for source, target in [('package/build/libv86.js','libv86.js'),('package/build/v86.wasm','v86.wasm'),('package/build/v86-fallback.wasm','v86-fallback.wasm'),('package/LICENSE','v86-license.txt')]:
                    content=archive.extractfile(source).read()
                    if target=='libv86.js':
                        # Pinned upstream scheduler can receive a late 9p IRQ after destroy().
                        # Stop was already awaited; the terminated Worker must not be used.
                        old=b'this.worker.postMessage({t:b,tick:c})'
                        if content.count(old)!=1:raise ValueError('Pinned v86 scheduler patch no longer matches')
                        content=content.replace(old,b'this.worker&&this.worker.postMessage({t:b,tick:c})')
                    (output/target).write_bytes(content)
                test_module=cache/'package/build/libv86.mjs';test_module.parent.mkdir(parents=True,exist_ok=True)
                test_module.write_bytes(archive.extractfile('package/build/libv86.mjs').read())
        elif not name.endswith('.apk'):
            target={'seabios.bin':'firmware.bin','vgabios.bin':'display-rom.bin'}.get(name,name)
            (output/target).write_bytes(data)
        else:
            # APK v2 consists of concatenated gzip/tar members. Never extract paths on Windows.
            with tarfile.open(fileobj=io.BytesIO(gzip.decompress(data)), mode='r:', ignore_zeros=True) as archive:
                for member in archive:
                    path = member.name.removeprefix('./').rstrip('/')
                    if not path or path.startswith('.') or '..' in path.split('/') or path.startswith('/'): continue
                    if not (member.isfile() or member.isdir() or member.issym() or member.islnk()): continue
                    info = copy.copy(member); info.name=path; info.uid=0; info.gid=0; info.uname='root'; info.gname='root'; info.mtime=0; info.pax_headers={}
                    payload=archive.extractfile(member).read() if member.isfile() else None
                    entries[path]=(info,payload)
    def put(path, payload, mode=0o644):
        info=tarfile.TarInfo(path); info.size=len(payload); info.mode=mode; info.mtime=0
        entries[path]=(info,payload)
    subprocess.run(['node',str(HERE/'canonicalize-sandbox-wasm.cjs'),str(output.resolve()),str((cache/'wabt/index.js').resolve())],check=True)
    # APK triggers normally install BusyBox applet links. Do it without running packages.
    for name in ('sh','ash','cat','ls','mkdir','rm','cp','mv','pwd','echo','printf','grep','sed','awk','head','tail','wc','sort','cut','tr','find','xargs','date','sleep','env','true','false','touch','chmod','tar','gzip','gunzip','base64','sha256sum','du','df','timeout','kill','ps','stty','readlink','uname'):
        path='bin/'+name
        if path not in entries:
            info=tarfile.TarInfo(path); info.type=tarfile.SYMTYPE; info.linkname='/bin/busybox'; info.mode=0o777
            entries[path]=(info,None)
    for path in ('dev','proc','tmp','work','root','bridge'):
        info=tarfile.TarInfo(path);info.type=tarfile.DIRTYPE;info.mode=0o755; entries[path]=(info,None)
    put('etc/passwd', b'root:x:0:0:Sandbox:/root:/bin/sh\n')
    put('etc/group', b'root:x:0:\n')
    put('etc/profile', b'export HOME=/root PATH=/usr/local/bin:/usr/bin:/bin\ncd /work\n')
    put('usr/local/bin/node', b'#!/bin/sh\nexec /usr/bin/node --jitless --no-expose-wasm "$@"\n',0o755)
    put('init', b'''#!/bin/busybox sh
export PATH=/usr/local/bin:/usr/bin:/bin HOME=/root TERM=dumb
/bin/busybox mount -t devtmpfs dev /dev
/bin/busybox mount -t proc proc /proc
/bin/busybox mkdir -p /bridge
/bin/busybox mount -t 9p -o trans=virtio,version=9p2000.L host9p /bridge
/bin/busybox stty -echo
cd /work
printf '\\nAIA_GUEST_READY\\n'
exec /bin/sh
''',0o755)
    # v86's documented v3 9p tree loads only used files, always from APK assets.
    root=[];dirs={'':root};total=0;data_dir=output/'fs';data_dir.mkdir(exist_ok=True)
    def directory(path):
        if path in dirs:return dirs[path]
        parent,_,name=path.rpartition('/');children=[]
        directory(parent).append([name,0,0,stat.S_IFDIR|0o755,0,0,children]);dirs[path]=children
        return children
    live=set()
    for path,(info,payload) in sorted(entries.items()):
        if info.isdir():directory(path);continue
        if info.islnk():
            target=entries.get(info.linkname.removeprefix('./'))
            if not target or target[1] is None: raise ValueError('Unsupported hardlink: '+path)
            payload=target[1]; mode=stat.S_IFREG|info.mode
        elif info.issym(): payload=None;mode=stat.S_IFLNK|info.mode
        else: payload=payload or b'';mode=stat.S_IFREG|info.mode
        parent,_,name=path.rpartition('/')
        if payload is None:node=[name,0,0,mode,0,0,info.linkname]
        else:
            filename=sha(payload)+'.bin';live.add(filename);(data_dir/filename).write_bytes(payload)
            node=[name,len(payload),0,mode,0,0,filename];total+=len(payload)
        directory(parent).append(node)
    for old in data_dir.iterdir():
        if old.is_file() and re.fullmatch(r'[0-9a-f]{64}[.]bin',old.name) and old.name not in live:old.unlink()
    (output/'fs.json').write_text(json.dumps({'version':3,'size':total,'fsroot':root},separators=(',',':')),encoding='utf-8')
    for obsolete in ('rootfs.gz','initrd.gz','seabios.bin','vgabios.bin'):
        if (output/obsolete).exists():(output/obsolete).unlink()
    (output/'sources.json').write_text(json.dumps(lock,indent=2)+'\n',encoding='utf-8')
    print('rootfs files',len(live),'raw bytes',total,flush=True)
    print('Total generated assets',sum(p.stat().st_size for p in output.rglob('*') if p.is_file()),flush=True)

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--cache',type=pathlib.Path,default=HERE/'out/sandbox-prep')
    parser.add_argument('--output',type=pathlib.Path,default=HERE/'assets/sandbox')
    parser.add_argument('--lock',type=pathlib.Path,default=HERE/'sandbox-sources.json')
    parser.add_argument('--create-lock',action='store_true')
    args=parser.parse_args()
    if args.create_lock:
        lock=create_lock(args.cache);args.lock.write_text(json.dumps(lock,indent=2)+'\n',encoding='utf-8')
    else: lock=json.loads(args.lock.read_text(encoding='utf-8'))
    rebuild(lock,args.cache,args.output)
