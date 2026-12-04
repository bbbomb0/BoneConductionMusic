"""Run the actual Android route script against a fake mixer, never real controls."""
import argparse
import json
import subprocess
import shlex
from pathlib import Path

import os, tempfile
A = os.environ.get('ADB', 'adb')
HERE = Path(tempfile.mkdtemp(prefix='bcm-route-fixture-'))
print('EVIDENCE=' + str(HERE))
D = '/data/local/tmp/bcm-pcm-fixture'

def adb(*args):
    r = subprocess.run([A, *args], capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=40)
    with (HERE / 'fixture-ledger.jsonl').open('a', encoding='utf-8') as f:
        f.write(json.dumps(dict(command=[A, *args], stdout=r.stdout, stderr=r.stderr, exit_status=r.returncode), ensure_ascii=False) + '\n')
    if r.returncode:
        raise RuntimeError(r.stderr + r.stdout)
    return r.stdout

def root(command):
    return adb('shell', 'su -c ' + shlex.quote(command))

parser = argparse.ArgumentParser()
parser.add_argument('repo', type=Path, help='source checkout (only route script is read)')
parser.add_argument('--label', default='MODIFIED')
args = parser.parse_args()
root('mkdir -p ' + D + '; chmod 777 ' + D + '; rm -f ' + D + '/supervisor/cancel-fixture-*')
s = (args.repo / 'app/src/main/assets/pcm_route.sh').read_text(encoding='utf-8')
s = s.replace('TINYMIX=/system_ext/bin/tinymix', 'TINYMIX=' + D + '/tinymix')
s = s.replace('ROOT=/data/adb/soundengine', 'ROOT=' + D + '/supervisor')
(HERE / 'fixture-route.sh').write_text(s, encoding='utf-8', newline='\n')
mock = r'''#!/system/bin/sh
D=/data/local/tmp/bcm-pcm-fixture
shift 2
case "$1" in
 1337|'Haptics Source') f=source; name='Haptics Source'; type=ENUM;;
 1220|'ASP PCM Slot') f=slot; name='ASP PCM Slot'; type=ENUM;;
 878|'I2SOUT4_CH3 DL8_CH1') f=ch1; name='I2SOUT4_CH3 DL8_CH1'; type=BOOL;;
 887|'I2SOUT4_CH4 DL8_CH2') f=ch2; name='I2SOUT4_CH4 DL8_CH2'; type=BOOL;;
 '') printf '878\tBOOL\t1\tI2SOUT4_CH3 DL8_CH1\tOff\n887\tBOOL\t1\tI2SOUT4_CH4 DL8_CH2\tOff\n1220\tENUM\t1\tASP PCM Slot\t2\n1337\tENUM\t1\tHaptics Source\tOff\n'; exit 0;;
 *) exit 2;;
esac
if [ $# -gt 1 ]; then
 if [ "$f" = source ] && [ "$2" = Off ] && [ -f "$D/fail" ] && [ -f "$D/played" ]; then echo injected_restore_failure >&2; exit 7; fi
 echo "$2" > "$D/$f"; exit 0
fi
v=$(cat "$D/$f")
if [ "$type" = BOOL ]; then [ "$v" = 1 ] && v=On || v=Off; echo "$name: $v"; else echo "$name: >$v"; fi
'''
(HERE / 'mock-tinymix.sh').write_text(mock, encoding='utf-8', newline='\n')
(HERE / 'mock-writer.sh').write_text('#!/system/bin/sh\ntouch ' + D + '/played\necho PCM_READY\nexec cat >/dev/null\n', encoding='utf-8', newline='\n')
for local, remote in [('fixture-route.sh', 'route'), ('mock-tinymix.sh', 'tinymix'), ('mock-writer.sh', 'writer')]:
    adb('push', str(HERE / local), D + '/' + remote)
root('chmod 755 ' + D + '/route ' + D + '/tinymix ' + D + '/writer')
results = []
for name, source, ch1, ch2, fail in [('off_eof', 'Off', 0, 0, False), ('unknown_pcm', 'PCM', 1, 0, False), ('restore_failure', 'Off', 0, 0, True), ('a2h_busy', 'A2H', 0, 0, False)]:
    root(f'rm -f {D}/fail {D}/played; echo {source} >{D}/source; echo 2 >{D}/slot; echo {ch1} >{D}/ch1; echo {ch2} >{D}/ch2; ' + (f'touch {D}/fail' if fail else ':'))
    command = f'''printf '\\000\\000' | sh {D}/route {D}/writer fixture-{name} $$ $(cat /proc/$$/stat | sed 's/.*) //' | awk '{{print $20}}'); r=$?; echo EXIT=$r; echo STATE=$(cat {D}/source),$(cat {D}/ch1),$(cat {D}/ch2)'''
    output = root(command)
    passed = {
        'off_eof': 'ROUTE_RESTORED' in output and 'STATE=Off,0,0' in output,
        'unknown_pcm': 'unknown_owner_not_adopted=1' in output,
        'restore_failure': 'ROUTE_RESTORED' not in output and 'ROUTE_ERROR=restore_unverified' in output,
        'a2h_busy': 'route_busy_source_A2H' in output and 'STATE=A2H,0,0' in output,
    }[name]
    results.append(dict(case=name, passed=passed, output=output))
    root(f'rm -f {D}/fail; sh {D}/route --recover >/dev/null 2>&1; true')
print(json.dumps(dict(label=args.label, results=results), ensure_ascii=False, indent=2))
(HERE / (args.label.lower() + '-route-results.json')).write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding='utf-8')
if args.label.upper() == 'MODIFIED':
    assert all(x['passed'] for x in results), results


if args.label.upper() == 'MODIFIED':
    import time
    extra=[]
    for mode in ['stop', 'app_kill', 'wrapper_kill']:
        root(f'rm -f {D}/fail {D}/played; echo Off >{D}/source; echo 2 >{D}/slot; echo 0 >{D}/ch1; echo 0 >{D}/ch2')
        token='fixture-'+mode
        starter=f"#!/system/bin/sh\necho $$ >{D}/app-pid\nast=$(sed 's/.*) //' /proc/$$/stat | awk '{{print $20}}')\nsleep 15 | sh {D}/route {D}/writer {token} $$ $ast\n"
        (HERE/'starter.sh').write_text(starter,encoding='utf-8',newline='\n')
        adb('push',str(HERE/'starter.sh'),D+'/starter')
        root(f'nohup sh {D}/starter >{D}/live.log 2>&1 </dev/null &')
        for i in range(40):
            if 'PCM_READY' in root(f'cat {D}/live.log'): break
            time.sleep(.1)
        time.sleep(1)
        assert root(f'cat {D}/source').strip()=='PCM', 'writer did not remain active'
        assert root(f'cat {D}/supervisor/pcm-state/token').strip()==token
        busy=root(f'sh {D}/route {D}/writer second $$ 1; true')
        assert 'ROUTE_ERROR=owned_pcm_busy' in busy,busy
        if mode=='stop': action=root(f'sh {D}/route --stop {token}; echo CONTROL_EXIT=$?')
        elif mode=='app_kill': action=root(f'kill -KILL $(cat {D}/app-pid)')
        else: action=root(f'kill -KILL $(cat {D}/supervisor/pcm-state/shell_pid)')
        for i in range(60):
            state=root(f'echo STATE=$(cat {D}/source),$(cat {D}/ch1),$(cat {D}/ch2); cat {D}/supervisor/last-result; test ! -d {D}/supervisor/pcm-state && echo NO_OWNER; true')
            if 'STATE=Off,0,0' in state and 'NO_OWNER' in state: break
            time.sleep(.1)
        passed='STATE=Off,0,0' in state and 'NO_OWNER' in state and token+' ROUTE_RESTORED' in state
        extra.append(dict(case=mode,passed=passed,control=action,busy=busy,state=state,log=root(f'cat {D}/live.log; tail -n 8 {D}/supervisor/watch.log')))
    (HERE/'supervisor-results.json').write_text(json.dumps(extra,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(extra,ensure_ascii=False,indent=2))
    assert all(x['passed'] for x in extra)
    # Exercise the real release ordering and ACK reporting with an isolated helper.
    # The mock cannot open real audio nodes or notify the HAL.
    handoff = r'''#!/system/bin/sh
D=/data/local/tmp/bcm-pcm-fixture
S=$D/supervisor/pcm-state
[ "$(cat "$S/released")" = "$1" ] && [ "$(cat "$S/token")" = "$1" ] || exit 90
[ "$(cat "$D/source"),$(cat "$D/ch1"),$(cat "$D/ch2")" = Off,0,0 ] || exit 91
flock -n 9 9>&9 || exit 92
p=$(cat "$S/writer_pid")
if [ -r /proc/$p/stat ] && [ "$(sed 's/.*) //' /proc/$p/stat | cut -d ' ' -f1)" != Z ]; then exit 93; fi
cat "$D/ack"
exit "$(cat "$D/ack-exit")"
'''
    (HERE/'mock-handoff.sh').write_text(handoff,encoding='utf-8',newline='\n')
    adb('push',str(HERE/'mock-handoff.sh'),D+'/pcm_handoff_v126')
    root(f'chmod 755 {D}/pcm_handoff_v126')
    ack_results=[]
    for name, reply, code, expected in [
        ('ack', 'HAL_STOP=confirmed ack=0100 no_pcm_data_written=1', 0, 'confirmed'),
        ('bad_ack', 'HAL_STOP=failed reason=ack errno=0', 9, 'failed'),
        ('forged_success', 'HAL_STOP=confirmed ack=0100 no_pcm_data_written=1', 9, 'failed'),
        ('unsupported', 'HAL_STOP=unsupported_profile', 10, 'unsupported')]:
        root(f'rm -f {D}/fail {D}/played; echo Off >{D}/source; echo 2 >{D}/slot; echo 0 >{D}/ch1; echo 0 >{D}/ch2; '
             f'echo {shlex.quote(reply)} >{D}/ack; echo {code} >{D}/ack-exit')
        command=f'''printf '\\000\\000' | sh {D}/route {D}/writer fixture-{name} $$ $(sed 's/.*) //' /proc/$$/stat | awk '{{print $20}}'); echo EXIT=$?'''
        output=root(command)
        passed=f'hal_stop={expected}' in output and 'ROUTE_RESTORED' in output and 'EXIT=0' in output
        ack_results.append(dict(case=name,passed=passed,output=output))
    root(f'rm -f {D}/pcm_handoff_v126')
    (HERE/'handoff-results.json').write_text(json.dumps(ack_results,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(ack_results,ensure_ascii=False,indent=2))
    assert all(x['passed'] for x in ack_results),ack_results
