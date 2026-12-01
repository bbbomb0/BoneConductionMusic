"""Build guarded arm64 HAL STOP helper from source (no ROM libraries)."""
import argparse,hashlib,platform,subprocess
from pathlib import Path
p=argparse.ArgumentParser(description=__doc__)
p.add_argument('--ndk',type=Path,required=True)
a=p.parse_args()
root=Path(__file__).resolve().parents[1]
host={'Windows':'windows-x86_64','Linux':'linux-x86_64','Darwin':'darwin-x86_64'}[platform.system()]
cc=a.ndk/'toolchains/llvm/prebuilt'/host/'bin'/('clang++.exe' if platform.system()=='Windows' else 'clang++')
out=root/'app/src/main/assets/pcm_handoff'
subprocess.run([str(cc),'--target=aarch64-linux-android29','-O2','-Wall','-Wextra','-Werror','-fPIE','-pie','-fno-exceptions','-fno-rtti','-static-libstdc++','-Wl,-z,max-page-size=16384',str(root/'app/src/main/cpp/pcm_handoff.cpp'),'-o',str(out)],check=True)
print('BUILT='+str(out))
print('SHA256='+hashlib.sha256(out.read_bytes()).hexdigest())
