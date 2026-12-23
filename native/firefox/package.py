"""Assemble the private Debian Firefox prefix from pinned ARM64 packages."""
import hashlib, pathlib, sys, subprocess, tempfile, tarfile, concurrent.futures, shutil
P=pathlib.Path
cache=P(sys.argv[1]).resolve()
out=P(sys.argv[2]).resolve()
cache.mkdir(parents=True,exist_ok=True)
out.parent.mkdir(parents=True,exist_ok=True)
audio = out.name == "audio.tgz"
def fetch(line):
    digest,path=line.split()
    f=cache/P(path).name
    for host in ['deb.debian.org','ftp.debian.org']:
        if f.exists() and hashlib.sha256(f.read_bytes()).hexdigest()==digest: return f
        subprocess.run(['curl','-fsSL','--max-time','90','https://'+host+'/debian/'+path,'-o',str(f)])
    if not f.exists() or hashlib.sha256(f.read_bytes()).hexdigest()!=digest: raise ValueError(path)
    return f
with tempfile.TemporaryDirectory(dir=cache) as tmp, concurrent.futures.ThreadPoolExecutor(8) as pool:
    root=P(tmp)
    for f in pool.map(fetch,P(__file__).with_name('audio.lock' if audio else 'packages.lock').read_text().splitlines()):
        with subprocess.Popen(['ar','p',str(f),'data.tar.xz'],stdout=subprocess.PIPE) as ar:
            subprocess.run(['tar','-xJf','-','-C',tmp],stdin=ar.stdout,check=True)
            if ar.wait(): raise ValueError(f)
    with tarfile.open(out,'w:gz',format=tarfile.USTAR_FORMAT,compresslevel=2) as tar:
        for f in sorted(root.rglob('*')):
            name=f.relative_to(root).as_posix()
            if audio and '/modules/' in name and f.name not in {
                'module-native-protocol-unix.so','libprotocol-native.so','module-pipe-sink.so','module-suspend-on-idle.so'
            }: continue
            if not name.startswith(('usr/bin/pulseaudio','usr/lib/','usr/share/fonts/','usr/share/X11/','usr/share/mime/','usr/share/glib-2.0/','usr/bin/update-mime-database','usr/bin/glib-compile-schemas','usr/share/doc/')):continue
            if name.startswith('usr/share/doc/') and f.name!='copyright':continue
            if f.is_dir() or len(name.encode())>99:continue
            if f.is_symlink() and (f.readlink().is_absolute() or len(str(f.readlink()).encode())>99):continue
            tar.add(f,arcname=name,recursive=False)
