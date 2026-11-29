"""Build the one-shot root HAL notification helper from source."""
import argparse
import hashlib
import subprocess
import tempfile
from pathlib import Path

p = argparse.ArgumentParser(description=__doc__)
p.add_argument('--sdk', type=Path, required=True)
p.add_argument('--jdk', type=Path, required=True)
a = p.parse_args()
root = Path(__file__).resolve().parents[1]
jar = a.sdk / 'platforms/android-37.0/android.jar'
d8 = a.sdk / 'build-tools/37.0.0/lib/d8.jar'
suffix = '.exe' if (a.jdk / 'bin/java.exe').exists() else ''
with tempfile.TemporaryDirectory(prefix='bcm-handoff-') as tmp:
    cls = Path(tmp)
    subprocess.run([str(a.jdk / ('bin/javac' + suffix)), '-encoding', 'UTF-8', '--release', '8', '-cp', str(jar), '-d', tmp, str(root / 'helper/PcmHandoff.java')], check=True)
    subprocess.run([str(a.jdk / ('bin/java' + suffix)), '-cp', str(d8), 'com.android.tools.r8.D8', '--min-api', '29', '--lib', str(jar), '--output', tmp, str(cls / 'PcmHandoff.class')], check=True)
    output = root / 'app/src/main/assets/pcm_handoff.dex'
    output.write_bytes((cls / 'classes.dex').read_bytes())
    print('BUILT=' + str(output))
    print('SHA256=' + hashlib.sha256(output.read_bytes()).hexdigest())
