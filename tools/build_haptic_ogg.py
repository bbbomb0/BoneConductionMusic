"""Build shipped OGG JNI libraries from the accompanying pinned sources; never installs."""
import argparse,hashlib,pathlib,platform,shutil,subprocess
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--ndk',required=True,type=pathlib.Path)
parser.add_argument('--sdk',required=True,type=pathlib.Path)
parser.add_argument('--output-dir',type=pathlib.Path,help='Optional jniLibs destination; keep accepted assets unchanged during verification')
args=parser.parse_args();repo=pathlib.Path(__file__).resolve().parents[1]
suffix='.exe' if platform.system()=='Windows' else ''
cmake_dirs=sorted((args.sdk/'cmake').glob('*/bin'))
if not cmake_dirs:parser.error('SDK CMake is required')
cmake=cmake_dirs[-1]/('cmake'+suffix);ninja=cmake.with_name('ninja'+suffix)
for abi in ['arm64-v8a','armeabi-v7a']:
    build=repo/'build/hapticogg'/abi
    commands=[
        [str(cmake),'-S',str(repo/'app/src/main/cpp/hapticogg'),'-B',str(build),'-G','Ninja',
         '-DCMAKE_MAKE_PROGRAM='+str(ninja),'-DCMAKE_TOOLCHAIN_FILE='+str(args.ndk.resolve()/'build/cmake/android.toolchain.cmake'),
         '-DANDROID_ABI='+abi,'-DANDROID_PLATFORM=android-29','-DCMAKE_BUILD_TYPE=Release',
         '-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384'],
        [str(cmake),'--build',str(build),'--parallel','4']]
    for command in commands:print(command,flush=True);subprocess.run(command,check=True)
    dest=(args.output_dir or repo/'app/src/main/jniLibs')/abi/'libhapticogg.so'
    dest.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(build/'libhapticogg.so',dest)
    print('BUILT='+str(dest)+' SHA256='+hashlib.sha256(dest.read_bytes()).hexdigest(),flush=True)
