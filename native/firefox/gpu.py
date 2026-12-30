"""Private Debian GL prefix. The NDK provides headers and a cross compiler, not the target libc."""
import hashlib, os, pathlib, subprocess, sys, tarfile, tempfile, zipfile, shutil
P=pathlib.Path
cache,out=map(lambda p:P(p).resolve(),sys.argv[1:3])
src=P(__file__).resolve().parent
cache.mkdir(parents=True,exist_ok=True)
out.parent.mkdir(parents=True,exist_ok=True)
def fetch(digest,path,filename=None):
    f=cache/(filename or P(path).name)
    if not f.exists() or hashlib.sha256(f.read_bytes()).hexdigest()!=digest:
        url=path if filename else 'https://deb.debian.org/debian/'+path
        subprocess.run(['curl','-fsSL','--retry','2','--max-time','180',url,'-o',str(f)],check=True)
    if hashlib.sha256(f.read_bytes()).hexdigest()!=digest: raise ValueError(path)
    return f
def unpack(f,root):
    root.mkdir(exist_ok=True)
    with subprocess.Popen(['ar','p',str(f),'data.tar.xz'],stdout=subprocess.PIPE) as ar:
        subprocess.run(['tar','-xJf','-','-C',str(root)],stdin=ar.stdout,check=True)
        if ar.wait(): raise ValueError(f)

with tempfile.TemporaryDirectory(dir=cache) as tmp:
    root=P(tmp)/'gpu'
    for line in (src/'gpu.lock').read_text().splitlines():
        unpack(fetch(*line.split()),root)
    arch='usr/lib/aarch64-linux-gnu'
    lib=root/arch
    driver=fetch('a869c8ed749dc1b68c7d04641726d821aa115fb2134f5069ea8cd8895e96b07f',
        'https://github.com/The412Banner/Banners-Turnip/releases/download/v27.0.0-20261223-r4/Turnip-v27.0.0-20261223-r4-A8xx-Linux.zip',
        'turnip-a8xx-r4.zip')
    with zipfile.ZipFile(driver) as z:
        z.extract('libvulkan_freedreno.so',lib)
        z.extract('meta.json',root)
        z.extract('freedreno_icd.aarch64.json',lib)
    # Use a Debian libc only as the link input. The device supplies its own libc.
    libc=P(tmp)/'libc'
    unpack(fetch('0966fc3da1a26cc57647c68b5736f791b6e7eb498173a7993f63b6c89b4ed4f5',
        'pool/main/g/glibc/libc6_2.41-12+deb13u5_arm64.deb'),libc)
    linker=P(os.environ['DIZZY_ANDROID_LINKER'])
    flags=['-Os','-fPIE','-pie','-nostdlib','-fno-stack-protector','-Wl,--allow-shlib-undefined']
    subprocess.run([str(linker),*flags,
        '-Wl,--dynamic-linker=/lib/ld-linux-aarch64.so.1',
        str(src/'gpu-probe.c'),str(lib/'libvulkan.so.1'),str(lib/'libEGL.so.1'),str(lib/'libGLESv2.so.2'),
        str(libc/arch/'libc.so.6'),'-o',str(root/'probe')],check=True)
    # Keep the window probes outside the cached GPU prefix. Existing installs
    # get the current probes without replacing a driver used by another app.
    amd=P(tmp)/'amd'
    unpack(fetch('b59b0625cd1a791375d40dab23a4d5d3d0641e3d0a773501becdc3725b7f99cf',
        'pool/main/g/glibc/libc6_2.41-12+deb13u5_amd64.deb'),amd)
    for abi,cc,loader,clib in [
        ('arm64',linker,'/lib/ld-linux-aarch64.so.1',libc/arch/'libc.so.6'),
        ('x64',linker.with_name('x86_64-linux-android30-clang'),'/lib64/ld-linux-x86-64.so.2',
         amd/'usr/lib/x86_64-linux-gnu/libc.so.6')]:
        subprocess.run([str(cc),*flags,'-Wall','-Werror','-Wl,--dynamic-linker='+loader,
            str(src/'gpu-window.c'),str(clib),'-o',str(out.parent/('gpu-window-'+abi))],check=True)
    if '--test-lvp' in sys.argv:
        temp=P(tmp)/'lvp'
        unpack(fetch('b73e1b64f26d55c981339533f3eb64397fda4a8e86dd5593ed15e1c48711141d',
            'pool/main/m/mesa/mesa-vulkan-drivers_25.0.7-2+deb13u1_arm64.deb'),temp)
        shutil.copy(temp/arch/'libvulkan_lvp.so',lib)
        shutil.copy(temp/'usr/share/vulkan/icd.d/lvp_icd.json',lib)
    with tarfile.open(out,'w:gz',format=tarfile.USTAR_FORMAT,compresslevel=2) as tar:
        for f in sorted(root.rglob('*')):
            name=f.relative_to(root).as_posix()
            if f.is_dir() or len(name.encode())>99: continue
            if name.startswith('usr/share/') and f.name not in ('copyright','50_mesa.json'): continue
            if '/dri/' in name and f.name not in ('zink_dri.so','libdril_dri.so'): continue
            if f.is_symlink() and f.readlink().is_absolute(): continue
            tar.add(f,arcname=name,recursive=False)
