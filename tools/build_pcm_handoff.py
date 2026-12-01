"""Build guarded arm64 HAL STOP helper from source (no ROM libraries)."""
import argparse,hashlib,platform,subprocess
from pathlib import Path
p=argparse.ArgumentParser(description=__doc__)
p.add_argument('--ndk',type=Path,required=True)
p.add_argument('--output',type=Path,help='Output executable; defaults to the bundled asset')
a=p.parse_args()
root=Path(__file__).resolve().parents[1]
host={'Windows':'windows-x86_64','Linux':'linux-x86_64','Darwin':'darwin-x86_64'}[platform.system()]
cc=a.ndk/'toolchains/llvm/prebuilt'/host/'bin'/('clang++.exe' if platform.system()=='Windows' else 'clang++')
out=a.output or root/'app/src/main/assets/pcm_handoff'
out.parent.mkdir(parents=True,exist_ok=True)
source=root/'app/src/main/cpp'
for required in [cc,source/'pcm_handoff.cpp',source/'haptic_stop_protocol.c',source/'haptic_stop_protocol.h']:
    if not required.is_file():p.error('File not found: '+str(required))
# Match the accepted helper's compile mode; the C probe has explicit C linkage.
subprocess.run([str(cc),'--target=aarch64-linux-android29','-O2','-fPIE','-pie','-fno-exceptions','-fno-rtti','-nostdlib++','-Wall','-Wextra','-Werror','-Wl,-z,max-page-size=16384',str(source/'pcm_handoff.cpp'),'-x','c++',str(source/'haptic_stop_protocol.c'),'-o',str(out)],check=True)
print('BUILT='+str(out))
print('SHA256='+hashlib.sha256(out.read_bytes()).hexdigest())
