#!/usr/bin/env bash
# Samples an app's CPU time, memory and the phone's thermal state every 10 s,
# through adb, for analyze.py. See README.md.
#
#   sample.sh [--all] <package> <seconds> <output file>
#
# --all also samples the app's other processes (<package>:<name>), such as a
# browser's renderer and network processes.
set -euo pipefail

all=false
if [ "${1:-}" = "--all" ]; then
  all=true
  shift
fi
if [ "$#" -ne 3 ]; then
  echo "usage: $0 [--all] <package> <seconds> <output file>" >&2
  exit 2
fi
package=$1
seconds=$2
out=$3
adb=${ADB:-adb}
interval=10

# pidof fails when the app does not run: the check below says so.
pid=$("$adb" shell pidof "$package" | tr -d '\r' || true)
if [ -z "$pid" ]; then
  echo "$package does not run" >&2
  exit 1
fi

{
  echo "package $package"
  echo "pid $pid"
  echo "clk_tck $("$adb" shell getconf CLK_TCK | tr -d '\r')"
  echo "device $("$adb" shell getprop ro.product.model | tr -d '\r')"
} >"$out"

end=$(($(date +%s) + seconds))
while :; do
  now=$(date +%s)
  if $all; then
    # The processes of now: a renderer can start or end during a run.
    pids=$("$adb" shell ps -A -o PID,NAME | tr -d '\r' |
      awk -v p="$package" '$2 == p || index($2, p ":") == 1 { print $1 }' | tr '\n' ' ')
  else
    pids=$pid
  fi
  # One adb call for the CPU, so that its values are from one moment. A
  # process or a thread can end between the list and its read: it is left out.
  {
    echo "=== tick $now"
    # Each thread's line ends with its schedstat: its time on a CPU in ns, its
    # time waiting for one, and how many times it ran.
    "$adb" shell "for p in $pids; do echo '--- process'; cat /proc/\$p/stat 2>/dev/null; echo '--- threads'; for t in /proc/\$p/task/*; do l=\$(cat \$t/stat 2>/dev/null) && echo \"\$l schedstat \$(cat \$t/schedstat 2>/dev/null)\"; done; done; true" | tr -d '\r'
    echo "--- meminfo"
    "$adb" shell dumpsys meminfo "$package" | tr -d '\r'
    echo "--- thermal"
    "$adb" shell dumpsys thermalservice | tr -d '\r'
    echo "--- battery"
    "$adb" shell dumpsys battery | tr -d '\r'
  } >>"$out"
  if [ "$("$adb" shell pidof "$package" | tr -d '\r')" != "$pid" ]; then
    echo "$package stopped" >&2
    exit 1
  fi
  [ "$now" -ge "$end" ] && break
  sleep $((interval - ($(date +%s) - now) > 0 ? interval - ($(date +%s) - now) : 0))
done
