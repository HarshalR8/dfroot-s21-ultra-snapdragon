#!/system/bin/sh
# pinlock.sh: pin critical daemon text pages resident (mlock) so screen-off
# memory reclaim can't evict + bad-refault them. That refault is what kills
# ueventd/vold with SIGBUS and triggers reboot,vold-failed on this p3q unit
# (DirtyFrag page-cache corruption). Costs ~13MB RAM, no battery impact.
# Invoked (short, avoids the 70-char sudShell truncation) as:
#   sh /data/adb/ksu/pinlock.sh
# See tools/pin/ for the C source and the diagnosis.
D=/data/adb/ksu
BIN=$D/bin/pinlock
[ -x "$BIN" ] || { echo "pinlock: binary missing at $BIN"; exit 1; }
# Replace a live previous instance (same-boot re-Load). The pidfile lives on
# /data and survives reboots, so a stale pid may have been reused by another
# process after a reboot -- only kill it if it is actually pinlock.
OLD=$(cat "$D/pinlock.pid" 2>/dev/null)
if [ -n "$OLD" ] && readlink "/proc/$OLD/exe" 2>/dev/null | grep -q '/pinlock$'; then
  kill "$OLD" 2>/dev/null
fi
# init covers ueventd (symlink). Missing paths are skipped by the binary.
setsid "$BIN" \
  /system/bin/init \
  /system/bin/vold \
  /system/bin/servicemanager \
  /system/bin/apexd \
  /system/bin/lmkd \
  /system/bin/logd \
  </dev/null >"$D/pinlock.log" 2>&1 &
sleep 1
echo "pinlock: $(tail -1 "$D/pinlock.log" 2>/dev/null)"
