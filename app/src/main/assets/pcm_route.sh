#!/system/bin/sh
set -u
TINYMIX=/system/bin/tinymix
BIN=${1:-}
[ -x "$BIN" ] || { echo ROUTE_ERROR=streamer_not_executable; exit 20; }
read_bool() {
  v=$($TINYMIX -D 0 "$1" 2>&1) || return 1
  case "$v" in *": On") echo 1;; *": Off") echo 0;; *) return 1;; esac
}
read_enum() {
  v=$($TINYMIX -D 0 "$1" 2>&1) || return 1
  printf '%s\n' "$v" | sed -n 's/.*>\([^ ]*\).*/\1/p'
}
BASE_CH1=$(read_bool 878) || { echo ROUTE_ERROR=read_ch1; exit 21; }
BASE_CH2=$(read_bool 887) || { echo ROUTE_ERROR=read_ch2; exit 22; }
BASE_SLOT=$(read_enum 1220) || { echo ROUTE_ERROR=read_slot; exit 23; }
BASE_SOURCE=$(read_enum 1337) || { echo ROUTE_ERROR=read_source; exit 24; }
TARGET_ROUTE=0
ROUTE_CHANGED=0
if [ "$BASE_SOURCE" = PCM ] && [ "$BASE_CH1" = 1 ] && [ "$BASE_CH2" = 0 ] && [ "$BASE_SLOT" = 2 ]; then
  TARGET_ROUTE=1
  echo ROUTE_ADOPTED source=PCM slot=2 dl8_ch1=1 dl8_ch2=0
elif [ "$BASE_SOURCE" = Off ] && [ "$BASE_CH1" = 0 ] && [ "$BASE_CH2" = 0 ]; then
  ROUTE_CHANGED=1
  echo ROUTE_CONFIGURING from=Off
else
  echo ROUTE_ERROR=route_busy_source_${BASE_SOURCE}_ch1_${BASE_CH1}_ch2_${BASE_CH2}
  exit 25
fi
restore_route() {
  if [ "$ROUTE_CHANGED" != 1 ]; then
    echo ROUTE_PRESERVED source=${BASE_SOURCE}_slot_${BASE_SLOT}_ch1_${BASE_CH1}_ch2_${BASE_CH2}
    return
  fi
  $TINYMIX -D 0 1337 Off >/dev/null 2>&1
  $TINYMIX -D 0 878 "$BASE_CH1" >/dev/null 2>&1
  $TINYMIX -D 0 887 "$BASE_CH2" >/dev/null 2>&1
  $TINYMIX -D 0 1220 "$BASE_SLOT" >/dev/null 2>&1
  $TINYMIX -D 0 1337 "$BASE_SOURCE" >/dev/null 2>&1
  echo ROUTE_RESTORED
}
trap restore_route EXIT HUP INT TERM
if [ "$TARGET_ROUTE" != 1 ]; then
  $TINYMIX -D 0 1220 2 >/dev/null || { echo ROUTE_ERROR=set_pcm_slot; exit 26; }
  $TINYMIX -D 0 878 1 >/dev/null || { echo ROUTE_ERROR=enable_dl8_ch1; exit 27; }
  $TINYMIX -D 0 887 0 >/dev/null || { echo ROUTE_ERROR=disable_dl8_ch2; exit 28; }
  $TINYMIX -D 0 1337 PCM >/dev/null || { echo ROUTE_ERROR=select_pcm; exit 29; }
fi
[ "$(read_enum 1220)" = 2 ] || { echo ROUTE_ERROR=verify_pcm_slot; exit 30; }
[ "$(read_bool 878)" = 1 ] || { echo ROUTE_ERROR=verify_dl8_ch1; exit 31; }
[ "$(read_bool 887)" = 0 ] || { echo ROUTE_ERROR=verify_dl8_ch2; exit 32; }
[ "$(read_enum 1337)" = PCM ] || { echo ROUTE_ERROR=verify_pcm_source; exit 33; }
echo ROUTE_CONFIGURED source=PCM slot=2 dl8_ch1=1 dl8_ch2=0
"$BIN" 0 8 1 48000 512
RC=$?
echo PCM_EXIT=$RC
exit "$RC"
