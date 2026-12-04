#!/system/bin/sh
# v3: zero-fork builtin supervisor watch + dynamic Afe_ISR IRQ affinity steering (restored on stop)
#     + read-only CS40L26 f0_stored probe + root-only journal + kernel flock + cross-ROM tinymix.
# Invariants preserved: no unknown PCM adoption, no forced A2H, readback-verified restore, cancel-before-probe.
set -u
TINYMIX=/system_ext/bin/tinymix
TINYMIX_RESOLVED=0
ROOT=/data/adb/soundengine
HANDOFF=${0%/*}/pcm_handoff_v126
STATE=$ROOT/pcm-state
SETSID=/system/bin/setsid
umask 077
mkdir -p "$ROOT" || exit 40
chmod 700 "$ROOT" || exit 40
SOURCE='Haptics Source'
SLOT='ASP PCM Slot'
CH1='I2SOUT4_CH3 DL8_CH1'
CH2='I2SOUT4_CH4 DL8_CH2'
IFS= read -r boot < /proc/sys/kernel/random/boot_id || exit 40

# Pure shell builtin readers: zero cat/sed/awk/subshell forks inside the live --watch loop.
read_field() {
  _rf_var=$1
  _rf_key=$2
  eval "$_rf_var=''"
  [ -r "$STATE/$_rf_key" ] || return 1
  IFS= read -r "$_rf_var" < "$STATE/$_rf_key" 2>/dev/null || return 1
}
field() {
  _f_val=''
  read_field _f_val "$1" && printf '%s\n' "$_f_val"
}
read_start_of() {
  _rso_var=$1
  _rso_pid=${2:-}
  eval "$_rso_var=''"
  case "$_rso_pid" in ''|0|*[!0-9]*) return 1;; esac
  [ -r "/proc/$_rso_pid/stat" ] || return 1
  IFS= read -r _rso_line < "/proc/$_rso_pid/stat" 2>/dev/null || return 1
  _rso_rest=${_rso_line##*') '}
  [ "$_rso_rest" != "$_rso_line" ] || return 1
  set -f
  # Word-split procfs fields after the closing ')' of comm; $1 is state, $20 is starttime (field 22).
  set -- $_rso_rest
  set +f
  [ "${1:-}" != "Z" ] || return 1
  [ $# -ge 20 ] || return 1
  shift 19
  [ -n "${1:-}" ] || return 1
  eval "$_rso_var=\$1"
}
start_of() {
  _so_val=''
  read_start_of _so_val "$1" && printf '%s\n' "$_so_val"
}
same_process() {
  _sp_actual=''
  [ -n "${2:-}" ] && read_start_of _sp_actual "$1" && [ "$_sp_actual" = "$2" ]
}

# One-time read-only CS40L26 calibrated F0 probe (app UID lacks SELinux read access to sysfs).
report_hw_f0() {
  _prop_f0=''
  if [ -x /system/bin/getprop ]; then
    _prop_f0=$(/system/bin/getprop ro.odm.mm.vibrator.cs_sys_f0_path 2>/dev/null || :)
    case "$_prop_f0" in ''|/*) ;; *) _prop_f0="/$_prop_f0";; esac
  fi
  for _f0_p in "$_prop_f0" \
      /sys/bus/i2c/drivers/cs40l26/1-0043/input/input3/calibration/f0_stored \
      /sys/devices/platform/soc/13930000.i2c/i2c-1/1-0043/input/input3/calibration/f0_stored; do
    [ -n "$_f0_p" ] && [ -r "$_f0_p" ] || continue
    IFS= read -r _f0_raw < "$_f0_p" 2>/dev/null || continue
    _f0_hex=${_f0_raw#0x}
    _f0_hex=${_f0_hex#0X}
    _f0_hex=${_f0_hex%%[[:space:]]*}
    case "$_f0_hex" in ''|*[!0-9a-fA-F]*) continue;; esac
    [ "${#_f0_hex}" -le 8 ] || continue
    _f0_dec=$((0x$_f0_hex))
    # Sanity bounds: 20 Hz .. 500 Hz in CS40L26 Q10.14 format (raw / 16384).
    if [ "$_f0_dec" -gt 327680 ] && [ "$_f0_dec" -lt 8192000 ]; then
      _f0_int=$((_f0_dec / 16384))
      _f0_frac=$((((_f0_dec % 16384) * 1000 + 8192) / 16384))
      if [ "$_f0_frac" -ge 1000 ]; then
        _f0_int=$((_f0_int + 1))
        _f0_frac=$((_f0_frac - 1000))
      fi
      _f0_line=$(printf 'PCM_HW_F0 raw=%s hz=%d.%03d' "$_f0_hex" "$_f0_int" "$_f0_frac")
      printf '%s\n' "$_f0_line"
      printf '%s\n' "$_f0_line" > "$ROOT/last-hw-f0" 2>/dev/null || :
      return 0
    fi
  done
  return 0
}

# Dynamically locate Afe_ISR_Handle in /proc/interrupts (never hardcode IRQ numbers), steer off
# GPU-crowded cpu0 onto quiet mid core cpu4, and journal the prior mask for guaranteed restore.
steer_audio_irq() {
  [ "$ROOT" = "/data/adb/soundengine" ] || return 0
  [ -r /proc/interrupts ] || return 0
  [ -r /sys/devices/system/cpu/cpu4/online ] || return 0
  IFS= read -r _c4 < /sys/devices/system/cpu/cpu4/online 2>/dev/null || return 0
  [ "$_c4" = 1 ] || return 0
  _afe_irq=''
  while IFS= read -r _iline; do
    case "$_iline" in
      *Afe_ISR_Handle*)
        _num=${_iline%%:*}
        _num=${_num##* }
        case "$_num" in ''|*[!0-9]*) ;; *) _afe_irq=$_num; break;; esac
        ;;
    esac
  done < /proc/interrupts
  [ -n "$_afe_irq" ] || return 0
  _aff_path="/proc/irq/$_afe_irq/smp_affinity_list"
  [ -w "$_aff_path" ] || return 0
  IFS= read -r _old_aff < "$_aff_path" 2>/dev/null || return 0
  [ -n "$_old_aff" ] || return 0
  if [ "$_old_aff" = "4" ]; then return 0; fi
  if printf '4\n' > "$_aff_path" 2>/dev/null; then
    printf '%s\n' "$_afe_irq" > "$STATE/irq_num"
    printf '%s\n' "$_old_aff" > "$STATE/irq_affinity"
    echo "PCM_IRQ_AFFINITY irq=$_afe_irq name=Afe_ISR_Handle old=$_old_aff new=4"
  fi
  return 0
}
restore_audio_irq() {
  read_field _ri_num irq_num || return 0
  read_field _ri_old irq_affinity || return 0
  case "$_ri_num" in ''|*[!0-9]*) return 0;; esac
  [ -n "$_ri_old" ] || return 0
  _ri_path="/proc/irq/$_ri_num/smp_affinity_list"
  if [ -w "$_ri_path" ]; then
    printf '%s\n' "$_ri_old" > "$_ri_path" 2>/dev/null || :
  fi
  return 0
}

resolve_tinymix() {
  [ "$TINYMIX_RESOLVED" = 1 ] && return 0
  found_exec=0
  for cand in "$TINYMIX" /system_ext/bin/tinymix /system/bin/tinymix /vendor/bin/tinymix /odm/bin/tinymix; do
    [ -x "$cand" ] || continue
    found_exec=1
    if "$cand" -D 0 "$SOURCE" >/dev/null 2>&1; then
      TINYMIX=$cand
      TINYMIX_RESOLVED=1
      return 0
    fi
  done
  if [ "$found_exec" = 0 ]; then
    echo "ROUTE_ERROR=tinymix_not_found"
  else
    echo "ROUTE_ERROR=tinymix_exec_failed"
  fi
  return 1
}
read_bool() {
  v=$("$TINYMIX" -D 0 "$1" 2>&1) || return 1
  case "$v" in *': On') echo 1;; *': Off') echo 0;; *) return 1;; esac
}
read_enum() {
  v=$("$TINYMIX" -D 0 "$1" 2>&1) || return 1
  value=$(printf '%s\n' "$v" | sed -n 's/.*>\([^ ]*\).*/\1/p')
  [ -n "$value" ] || return 1
  echo "$value"
}
set_ctl() {
  if ! "$TINYMIX" -D 0 "$1" "$2"; then
    echo "ROUTE_ERROR=set_failed control=$1 value=$2"; return 1
  fi
}
valid_controls() {
  resolve_tinymix || return 1
  list=$("$TINYMIX" -D 0) || { echo "ROUTE_ERROR=tinymix_list_failed"; return 1; }
  bad=$(printf '%s\n' "$list" | awk -F '\t' '
    BEGIN {
      req_type[1]="BOOL"; req_name[1]="I2SOUT4_CH3 DL8_CH1"
      req_type[2]="BOOL"; req_name[2]="I2SOUT4_CH4 DL8_CH2"
      req_type[3]="ENUM"; req_name[3]="ASP PCM Slot"
      req_type[4]="ENUM"; req_name[4]="Haptics Source"
    }
    {
      name = $4
      sub(/  +.*/, "", name)
      gsub(/^ +| +$/, "", name)
      for (i = 1; i <= 4; i++) {
        if ($2 == req_type[i] && $3 == 1 && name == req_name[i]) cnt[i]++
      }
    }
    END {
      for (i = 1; i <= 4; i++) {
        if ((cnt[i] + 0) != 1) { print req_name[i]; exit 0 }
      }
    }
  ')
  if [ -n "$bad" ]; then
    echo "ROUTE_ERROR=control_schema name=$bad"
    return 1
  fi
  return 0
}
clear_state() {
  old_token=''
  read_field old_token token || old_token=''
  case "$old_token" in ''|*[!a-zA-Z0-9_-]*) :;; *) rm -f "$ROOT/cancel-$old_token";; esac
  for key in token boot app_pid app_start shell_pid shell_start writer_pid writer_start base_source base_slot base_ch1 base_ch2 released irq_num irq_affinity; do rm -f "$STATE/$key"; done
  rmdir "$STATE"
}
result() {
  _rtok=''
  read_field _rtok token || _rtok=''
  printf '%s %s\n' "$_rtok" "$1" > "$ROOT/last-result.new"
  mv "$ROOT/last-result.new" "$ROOT/last-result"
  echo "$1 token=$_rtok"
}
stop_writer() {
  read_field wp writer_pid || wp=''
  read_field ws writer_start || ws=''
  if same_process "$wp" "$ws"; then
    # Triggers pcm_streamer's graceful SIGTERM handler (5 ms cosine fade-to-zero + silent tail).
    kill -TERM "$wp" 2>/dev/null || :
    i=0
    while same_process "$wp" "$ws" && [ "$i" -lt 20 ]; do sleep 0.05; i=$((i+1)); done
    if same_process "$wp" "$ws"; then kill -KILL "$wp" 2>/dev/null || :; fi
    i=0
    while same_process "$wp" "$ws" && [ "$i" -lt 10 ]; do sleep 0.1; i=$((i+1)); done
    same_process "$wp" "$ws" && { echo ROUTE_ERROR=writer_still_alive; return 1; }
  fi
  return 0
}
restore() {
  # Only our committed, same-boot journal can authorize restoration.
  [ "$(field boot)" = "$boot" ] || { echo ROUTE_ERROR=journal_boot_mismatch; return 1; }
  stop_writer || { restore_audio_irq; return 1; }
  restore_audio_irq
  resolve_tinymix || return 1
  bs=$(field base_source); bp=$(field base_slot); b1=$(field base_ch1); b2=$(field base_ch2)
  [ "$bs:$b1:$b2" = 'Off:0:0' ] || { echo ROUTE_ERROR=invalid_baseline; return 1; }
  case "$bp" in 0|1|2|3|4|5|6|7) :;; *) echo ROUTE_ERROR=invalid_slot; return 1;; esac
  cs=$(read_enum "$SOURCE") || { echo ROUTE_ERROR=restore_read_source; return 1; }
  cp=$(read_enum "$SLOT") || return 1
  c1=$(read_bool "$CH1") || return 1
  c2=$(read_bool "$CH2") || return 1
  case "$cs" in Off|PCM) :;; *) result ROUTE_ERROR=ownership_lost; return 1;; esac
  [ "$c2" = 0 ] && { [ "$cp" = "$bp" ] || [ "$cp" = 2 ]; } || { result ROUTE_ERROR=ownership_lost; return 1; }
  # Persist failed recovery for retry; never report success from exit codes alone.
  ok=1
  set_ctl "$SOURCE" Off || ok=0
  set_ctl "$CH1" "$b1" || ok=0
  set_ctl "$CH2" "$b2" || ok=0
  set_ctl "$SLOT" "$bp" || ok=0
  if [ "$ok" = 1 ] && [ "$(read_enum "$SOURCE")" = "$bs" ] && [ "$(read_bool "$CH1")" = "$b1" ] && [ "$(read_bool "$CH2")" = "$b2" ] && [ "$(read_enum "$SLOT")" = "$bp" ]; then
    # Commit our verified release while holding FD9. Native helper checks this
    # receipt, dead writer, current-ROM hash and exclusive PCM-node reservation.
    field token > "$STATE/released" || return 1
    handoff=failed
    if [ -x "$HANDOFF" ]; then
      reply=$(/system/bin/timeout 2 "$HANDOFF" "$(field token)" 9>&9 2>&1)
      hr=$?
      if [ "$hr" = 0 ] && [ "$reply" = 'HAL_STOP=confirmed ack=0100 no_pcm_data_written=1' ]; then handoff=confirmed
      elif [ "$hr" = 10 ] && [ "$reply" = 'HAL_STOP=unsupported_profile' ]; then handoff=unsupported
      fi
    else reply='HAL_STOP=failed reason=helper_missing'; hr=127
    fi
    printf '%s %s exit=%s\n' "$(field token)" "$reply" "$hr" > "$ROOT/last-handoff"
    echo "$reply exit=$hr"
    hs=$(read_enum "$SOURCE") || hs=UNKNOWN
    result "ROUTE_RESTORED source=Off verified=1 hal_stop=$handoff next_source=$hs acoustic_output_not_verified=1"
    clear_state || return 1
    return 0
  fi
  result ROUTE_ERROR=restore_unverified
  return 1
}
watch() {
  trap '' HUP INT
  token=$1
  while read_field _wt token && [ "$_wt" = "$token" ] && read_field _wb boot && [ "$_wb" = "$boot" ]; do
    read_field ap app_pid || ap=''
    read_field ast app_start || ast=''
    read_field sp shell_pid || sp=''
    read_field sst shell_start || sst=''
    if ! same_process "$ap" "$ast" || ! same_process "$sp" "$sst"; then
      # Signal only the exact recorded owner; release/recovery uses the kernel lock.
      if same_process "$sp" "$sst"; then kill -TERM "$sp" 2>/dev/null || :; fi
      i=0
      while same_process "$sp" "$sst" && [ "$i" -lt 20 ]; do sleep 0.1; i=$((i+1)); done
      if same_process "$sp" "$sst"; then kill -KILL "$sp" 2>/dev/null || :; fi
      sleep 0.1
      i=0
      while read_field _wt2 token && [ "$_wt2" = "$token" ] && [ "$i" -lt 5 ]; do
        /system/bin/sh "$0" --recover "$token" && return
        sleep 0.2
        i=$((i+1))
      done
      return
    fi
    sleep 1
  done
}
case "${1:-}" in
 --watch) watch "${2:-}"; exit $?;;
 --stop)
  token=${2:-}
  case "$token" in ''|*[!a-zA-Z0-9_-]*) echo ROUTE_ERROR=invalid_token; exit 20;; esac
  # A stop that beats startup must prevent that generation from ever acquiring,
  # even if tinymix is unavailable on the host ROM.
  touch "$ROOT/cancel-$token" || exit 40
  if read_field _st token && [ "$_st" = "$token" ]; then
    read_field sp shell_pid || sp=''
    read_field sst shell_start || sst=''
    same_process "$sp" "$sst" && kill -TERM "$sp" 2>/dev/null
    i=0
    while read_field _st token && [ "$_st" = "$token" ] && [ "$i" -lt 40 ]; do sleep 0.05; i=$((i+1)); done
    if read_field _st token && [ "$_st" = "$token" ]; then
      if same_process "$sp" "$sst"; then kill -KILL "$sp" 2>/dev/null || :; sleep 0.1; fi
      /system/bin/sh "$0" --recover "$token" || exit $?
    fi
  fi
  if [ -f "$ROOT/last-result" ] && grep -q "^$token ROUTE_RESTORED " "$ROOT/last-result"; then cat "$ROOT/last-result"; exit 0; fi
  exec 9>"$ROOT/pcm-gate" || exit 40
  if flock -n 9 9>&9 && { ! read_field _st2 token || [ "$_st2" != "$token" ]; }; then
    echo "ROUTE_CANCELLED token=$token never_acquired_or_already_released=1"
    exit 0
  fi
  echo ROUTE_ERROR=release_not_confirmed; exit 41;;
esac
# Do not delete this inode. Children close FD9 so a dead wrapper releases flock.
exec 9>"$ROOT/pcm-gate" || exit 40
flock -n 9 9>&9 || { echo ROUTE_ERROR=owned_pcm_busy; exit 42; }
if [ -d "$STATE" ] && [ "$(field boot)" != "$boot" ]; then
  clear_state || exit 43
  rm -f "$ROOT"/cancel-* 2>/dev/null || :
  echo ROUTE_OLD_BOOT_DISCARDED
fi
if [ "${1:-}" = --recover ]; then
  [ -d "$STATE" ] || exit 0
  [ -z "${2:-}" ] || [ "$(field token)" = "$2" ] || exit 43
  read_field sp shell_pid || sp=''
  read_field sst shell_start || sst=''
  same_process "$sp" "$sst" && { echo ROUTE_ERROR=owner_alive; exit 42; }
  valid_controls && restore
  exit $?
fi
BIN=${1:-}; TOKEN=${2:-}; APP_PID=${3:-}; APP_START=${4:-}
PERIOD=${5:-128}; PERIODS=${6:-4}; BUFFER_CONTROL=${7:-}; INPUT_MODE=${8:-raw}; SHM_PATH=${9:-}
case "$INPUT_MODE" in raw|framed-v1|shm-v2) :;; *) echo ROUTE_ERROR=unsupported_input_mode; exit 20;; esac
case "$PERIOD:$PERIODS" in 128:[234]|256:[234]|512:[234]) :;; *) echo ROUTE_ERROR=unsupported_buffer; exit 20;; esac
case "$TOKEN" in ''|*[!a-zA-Z0-9_-]*) echo ROUTE_ERROR=invalid_token; exit 20;; esac
[ ! -f "$ROOT/cancel-$TOKEN" ] || { echo ROUTE_ERROR=start_cancelled; exit 47; }
[ -x "$BIN" ] || { echo ROUTE_ERROR=streamer_not_executable; exit 20; }
same_process "$APP_PID" "$APP_START" || { echo ROUTE_ERROR=invalid_app_identity; exit 20; }
valid_controls || exit 21
if [ -d "$STATE" ]; then
  # No live owner can hold the lock here. Recover only a journal we actually own.
  restore || exit 44
fi
BASE_CH1=$(read_bool "$CH1") || exit 22
BASE_CH2=$(read_bool "$CH2") || exit 22
BASE_SLOT=$(read_enum "$SLOT") || exit 23
BASE_SOURCE=$(read_enum "$SOURCE") || exit 24
if [ "$BASE_SOURCE:$BASE_CH1:$BASE_CH2" != 'Off:0:0' ]; then
  echo "ROUTE_ERROR=route_busy_source_${BASE_SOURCE}_ch1_${BASE_CH1}_ch2_${BASE_CH2} unknown_owner_not_adopted=1"
  exit 25
fi
mkdir "$STATE" || exit 42
printf '%s\n' "$boot" > "$STATE/boot"
printf '%s\n' "$APP_PID" > "$STATE/app_pid"
printf '%s\n' "$APP_START" > "$STATE/app_start"
printf '%s\n' "$$" > "$STATE/shell_pid"
start_of "$$" > "$STATE/shell_start"
echo 0 > "$STATE/writer_pid"; echo 0 > "$STATE/writer_start"
echo "$BASE_SOURCE" > "$STATE/base_source"; echo "$BASE_SLOT" > "$STATE/base_slot"
echo "$BASE_CH1" > "$STATE/base_ch1"; echo "$BASE_CH2" > "$STATE/base_ch2"
echo "$TOKEN" > "$STATE/token"
finish() {
  rc=$?
  trap - EXIT HUP INT TERM
  stop_writer || rc=45
  if ! restore; then rc=46; fi
  exit "$rc"
}
trap finish EXIT
trap 'exit 0' HUP INT TERM
exec 8<&0
/system/bin/nohup $SETSID /system/bin/sh "$0" --watch "$TOKEN" </dev/null >>"$ROOT/watch.log" 2>&1 8<&- 9>&- &
echo "ROUTE_OWNER token=$TOKEN boot=$boot app=$APP_PID shell=$$"
[ ! -f "$ROOT/cancel-$TOKEN" ] || { echo ROUTE_ERROR=start_cancelled; exit 47; }
set_ctl "$SLOT" 2 || exit 26
set_ctl "$CH1" 1 || exit 27
set_ctl "$CH2" 0 || exit 28
set_ctl "$SOURCE" PCM || exit 29
[ "$(read_enum "$SLOT")" = 2 ] && [ "$(read_bool "$CH1")" = 1 ] && [ "$(read_bool "$CH2")" = 0 ] && [ "$(read_enum "$SOURCE")" = PCM ] || { echo ROUTE_ERROR=configure_readback; exit 30; }
echo ROUTE_CONFIGURED source=PCM slot=2 dl8_ch1=1 dl8_ch2=0
report_hw_f0
steer_audio_irq
# Explicit stdin duplication: asynchronous shells otherwise receive /dev/null.
"$BIN" 0 8 1 48000 "$PERIOD" "$PERIODS" "$BUFFER_CONTROL" "$INPUT_MODE" "$SHM_PATH" "$APP_PID" <&8 8<&- 9>&- &
wp=$!
echo "$wp" > "$STATE/writer_pid"
start_of "$wp" > "$STATE/writer_start"
wait "$wp"
rc=$?
echo PCM_EXIT=$rc
exit "$rc"
