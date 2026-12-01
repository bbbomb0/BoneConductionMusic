#!/system/bin/sh
# v1: root-only journal + kernel lock; no unknown PCM adoption, no forced A2H.
set -u
TINYMIX=/system/bin/tinymix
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
boot=$(cat /proc/sys/kernel/random/boot_id) || exit 40
field() { cat "$STATE/$1" 2>/dev/null; }
start_of() { sed 's/.*) //' "/proc/$1/stat" 2>/dev/null | awk '{if ($1 != "Z") print $20}'; }
same_process() {
  case "${1:-}" in ''|0|*[!0-9]*) return 1;; esac
  [ -n "${2:-}" ] && [ "$(start_of "$1")" = "$2" ]
}
read_bool() {
  v=$($TINYMIX -D 0 "$1" 2>&1) || return 1
  case "$v" in *': On') echo 1;; *': Off') echo 0;; *) return 1;; esac
}
read_enum() {
  v=$($TINYMIX -D 0 "$1" 2>&1) || return 1
  value=$(printf '%s\n' "$v" | sed -n 's/.*>\([^ ]*\).*/\1/p')
  [ -n "$value" ] || return 1
  echo "$value"
}
set_ctl() {
  if ! $TINYMIX -D 0 "$1" "$2"; then
    echo "ROUTE_ERROR=set_failed control=$1 value=$2"; return 1
  fi
}
valid_controls() {
  list=$($TINYMIX -D 0) || return 1
  for pair in 'BOOL|I2SOUT4_CH3 DL8_CH1' 'BOOL|I2SOUT4_CH4 DL8_CH2' 'ENUM|ASP PCM Slot' 'ENUM|Haptics Source'; do
    type=$(printf '%s' "$pair" | cut -d '|' -f1); name=$(printf '%s' "$pair" | cut -d '|' -f2)
    count=$(printf '%s\n' "$list" | awk -F '\t' -v t="$type" -v n="$name" '{sub(/  +.*/, "", $4); gsub(/^ +| +$/, "", $4); if ($2 == t && $3 == 1 && $4 == n) c++} END {print c+0}')
    [ "$count" = 1 ] || { echo "ROUTE_ERROR=control_schema name=$name"; return 1; }
  done
}
clear_state() {
  old_token=$(field token)
  case "$old_token" in ''|*[!a-zA-Z0-9_-]*) :;; *) rm -f "$ROOT/cancel-$old_token";; esac
  for key in token boot app_pid app_start shell_pid shell_start writer_pid writer_start base_source base_slot base_ch1 base_ch2 released; do rm -f "$STATE/$key"; done
  rmdir "$STATE"
}
result() {
  printf '%s %s\n' "$(field token)" "$1" > "$ROOT/last-result.new"
  mv "$ROOT/last-result.new" "$ROOT/last-result"
  echo "$1 token=$(field token)"
}
stop_writer() {
  wp=$(field writer_pid); ws=$(field writer_start)
  if same_process "$wp" "$ws"; then
    kill -TERM "$wp" 2>/dev/null || :
    i=0
    while same_process "$wp" "$ws" && [ "$i" -lt 10 ]; do sleep 0.1; i=$((i+1)); done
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
  stop_writer || return 1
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
  while [ "$(field token)" = "$token" ] && [ "$(field boot)" = "$boot" ]; do
    ap=$(field app_pid); ast=$(field app_start); sp=$(field shell_pid); sst=$(field shell_start)
    if ! same_process "$ap" "$ast" || ! same_process "$sp" "$sst"; then
      # Signal only the exact recorded owner; release/recovery uses the kernel lock.
      if same_process "$sp" "$sst"; then kill -TERM "$sp" 2>/dev/null || :; fi
      i=0
      while same_process "$sp" "$sst" && [ "$i" -lt 20 ]; do sleep 0.1; i=$((i+1)); done
      if same_process "$sp" "$sst"; then kill -KILL "$sp" 2>/dev/null || :; fi
      sleep 0.1
      i=0
      while [ "$(field token)" = "$token" ] && [ "$i" -lt 5 ]; do
        /system/bin/sh "$0" --recover "$token" && return
        sleep 0.2
        i=$((i+1))
      done
      return
    fi
    sleep 0.3
  done
}
case "${1:-}" in
 --watch) watch "${2:-}"; exit $?;;
 --stop)
  token=${2:-}
  case "$token" in ''|*[!a-zA-Z0-9_-]*) echo ROUTE_ERROR=invalid_token; exit 20;; esac
  # A stop that beats startup must prevent that generation from ever acquiring.
  touch "$ROOT/cancel-$token" || exit 40
  if [ "$(field token)" = "$token" ]; then
    sp=$(field shell_pid); sst=$(field shell_start)
    same_process "$sp" "$sst" && kill -TERM "$sp" 2>/dev/null
    i=0
    while [ "$(field token)" = "$token" ] && [ "$i" -lt 20 ]; do sleep 0.1; i=$((i+1)); done
    if [ "$(field token)" = "$token" ]; then
      if same_process "$sp" "$sst"; then kill -KILL "$sp" 2>/dev/null || :; sleep 0.1; fi
      /system/bin/sh "$0" --recover "$token" || exit $?
    fi
  fi
  if [ -f "$ROOT/last-result" ] && grep -q "^$token ROUTE_RESTORED " "$ROOT/last-result"; then cat "$ROOT/last-result"; exit 0; fi
  exec 9>"$ROOT/pcm-gate" || exit 40
  if flock -n 9 9>&9 && [ "$(field token)" != "$token" ]; then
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
  echo ROUTE_OLD_BOOT_DISCARDED
fi
if [ "${1:-}" = --recover ]; then
  [ -d "$STATE" ] || exit 0
  [ -z "${2:-}" ] || [ "$(field token)" = "$2" ] || exit 43
  sp=$(field shell_pid); sst=$(field shell_start)
  same_process "$sp" "$sst" && { echo ROUTE_ERROR=owner_alive; exit 42; }
  valid_controls && restore
  exit $?
fi
BIN=${1:-}; TOKEN=${2:-}; APP_PID=${3:-}; APP_START=${4:-}
PERIOD=${5:-128}; PERIODS=${6:-4}; BUFFER_CONTROL=${7:-}; INPUT_MODE=${8:-raw}
case "$INPUT_MODE" in raw|framed-v1) :;; *) echo ROUTE_ERROR=unsupported_input_mode; exit 20;; esac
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
# Explicit stdin duplication: asynchronous shells otherwise receive /dev/null.
"$BIN" 0 8 1 48000 "$PERIOD" "$PERIODS" "$BUFFER_CONTROL" "$INPUT_MODE" <&8 8<&- 9>&- &
wp=$!
echo "$wp" > "$STATE/writer_pid"
start_of "$wp" > "$STATE/writer_start"
wait "$wp"
rc=$?
echo PCM_EXIT=$rc
exit "$rc"
