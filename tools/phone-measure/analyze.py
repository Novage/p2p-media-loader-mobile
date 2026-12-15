#!/usr/bin/env python3
"""Summarizes a sample.sh output for a time window. See README.md.

    analyze.py <output file> [--from S] [--to S] [--settle S]

With a sample of several processes (sample.sh --all), the CPU is their sum,
and each process's share is given too.

--from and --to are seconds from the first sample (the whole run by default).
--settle (default 120) is the time from the window's start after which the
memory slope is measured, so that the first buffering does not count.
"""

import argparse
import re
import sys

# Thread groups, by the thread's name (15 characters at most on Linux). An OkHttp thread named
# after its host shows only the end of the host, and is in "other"; "Okio Watchdog" is Android's
# own HttpURLConnection, which Media3 uses, so it is in "other" too.
GROUPS = [
    ("engine (QuickJS)", re.compile(r"^p2pml-engine")),
    ("library Kotlin", re.compile(r"^p2pml-|^DefaultDispatch|^OkHttp")),
    ("WebRTC", re.compile(r"rtc|RTC|juice|sctp|Rtc")),
    ("Media3", re.compile(r"^ExoPlayer|^Exo|MediaCodec|AudioTrack|^Codec")),
]


def group_of(name):
    for group, pattern in GROUPS:
        if pattern.search(name):
            return group
    return "other"


def parse_stat(line):
    """(tid, name, utime + stime in ticks) of a /proc stat line."""
    line = line.partition(" schedstat ")[0]
    head, _, rest = line.rpartition(")")
    tid, _, name = head.partition(" (")
    fields = rest.split()
    # After the name: state is field 3; utime and stime are fields 14 and 15.
    return int(tid), name, int(fields[11]) + int(fields[12])


def parse(path):
    header = {}
    ticks = []
    tick = None
    section = None
    for raw in open(path, encoding="utf-8", errors="replace"):
        line = raw.rstrip("\n")
        if line.startswith("=== tick "):
            tick = {"at": int(line.split()[2]), "procs": {}, "threads": {}, "temps": {}}
            pid = None
            ticks.append(tick)
            section = None
            continue
        if line.startswith("--- "):
            section = line[4:]
            if section == "process":
                # A process whose stat cannot be read gives no pid: its threads are left out.
                pid = None
            continue
        if tick is None:
            key, _, value = line.partition(" ")
            header[key] = value
            continue
        if section == "process" and line.strip():
            pid, name, cpu = parse_stat(line)
            tick["procs"][pid] = (name, cpu)
        elif section == "threads" and line.strip() and pid is not None:
            tid, name, cpu = parse_stat(line)
            tick["threads"][(pid, tid)] = (name, cpu)
            # schedstat: ns on a CPU, ns waiting, times run (sample.sh since 2.8a).
            sched = line.partition(" schedstat ")[2].split()
            if len(sched) == 3:
                tick.setdefault("runs", {})[(pid, tid)] = (int(sched[0]), int(sched[2]))
        elif section == "meminfo":
            match = re.match(r"\s*(TOTAL PSS|Native Heap|Java Heap):\s+(\d+)", line)
            if match:
                tick.setdefault(match.group(1), int(match.group(2)))
        elif section == "thermal":
            match = re.match(r"\s*Thermal Status: (\d+)", line)
            if match:
                tick.setdefault("status", int(match.group(1)))
            # The HAL's current values; the "Cached temperatures" above them can be old.
            if line.startswith("Current temperatures from HAL"):
                tick["hal"] = True
            elif not line.startswith("\t"):
                tick.pop("hal", None)
            # mType 7 and 6 are a current and a voltage, not temperatures.
            match = re.search(r"mValue=([\d.-]+), mType=(\d+), mName=([^,]+)", line)
            if match and tick.get("hal") and match.group(2) not in ("6", "7"):
                tick["temps"][match.group(3)] = float(match.group(1))
        elif section == "battery":
            match = re.match(r"\s*temperature: (\d+)", line)
            if match:
                tick["battery"] = int(match.group(1)) / 10
    return header, ticks


def slope(points):
    """Least-squares slope of (x, y) points, in y per x unit."""
    n = len(points)
    if n < 2:
        return 0.0
    mx = sum(x for x, _ in points) / n
    my = sum(y for _, y in points) / n
    den = sum((x - mx) ** 2 for x, _ in points)
    return sum((x - mx) * (y - my) for x, y in points) / den if den else 0.0


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("path")
    parser.add_argument("--from", dest="start", type=float, default=0)
    parser.add_argument("--to", dest="end", type=float, default=None)
    parser.add_argument("--settle", type=float, default=120)
    args = parser.parse_args()

    header, ticks = parse(args.path)
    if len(ticks) < 2:
        sys.exit("fewer than 2 samples")
    t0 = ticks[0]["at"]
    # A sample with no data of the main process was taken as it stopped: it is left out.
    main_pid = int(header["pid"])
    window = [
        t
        for t in ticks
        if main_pid in t["procs"]
        and t["at"] - t0 >= args.start
        and (args.end is None or t["at"] - t0 <= args.end)
    ]
    if len(window) < 2:
        sys.exit("fewer than 2 samples in the window")
    first, last = window[0], window[-1]
    seconds = last["at"] - first["at"]
    hz = int(header.get("clk_tck", "100"))

    def percent(ticks_used):
        return 100.0 * ticks_used / hz / seconds

    print(f"{header.get('package')} on {header.get('device')}: {seconds} s, "
          f"from {first['at'] - t0} s to {last['at'] - t0} s")
    # A process that starts inside the window counts from 0. One that ends
    # inside it is not in the last sample, and its time is lost: say so.
    by_proc = {}
    for pid, (name, cpu) in last["procs"].items():
        by_proc[f"{name} ({pid})"] = cpu - first["procs"].get(pid, (name, 0))[1]
    ended = [f"{name} ({pid})" for pid, (name, _) in first["procs"].items()
             if pid not in last["procs"]]
    print(f"CPU, all threads: {percent(sum(by_proc.values())):.1f} % of one core")
    if len(by_proc) > 1:
        for name, used in sorted(by_proc.items(), key=lambda item: -item[1]):
            print(f"  process {name}: {percent(used):.1f} %")
    if ended:
        print(f"  ended in the window, not counted: {', '.join(ended)}")

    # A thread that ends inside the window is not in the last sample: its time
    # is in the process's total above, but not in the groups below.
    by_group, by_thread = {}, {}
    for key, (name, cpu) in last["threads"].items():
        before = first["threads"].get(key, (name, 0))[1]
        used = cpu - before
        group = "main (UI)" if key == (main_pid, main_pid) else group_of(name)
        by_group[group] = by_group.get(group, 0) + used
        by_thread[name] = by_thread.get(name, 0) + used
    for group, used in sorted(by_group.items(), key=lambda item: -item[1]):
        print(f"  {group:18} {percent(used):5.1f} %")
    # How often each thread ran: a wake-up each time, so the per-run cost of
    # hand-offs between threads shows as many short runs.
    runs = {}
    if "runs" in first and "runs" in last:
        for key, (ns, count) in last["runs"].items():
            name = last["threads"][key][0]
            ns0, count0 = first["runs"].get(key, (0, 0))
            total_ns, total_count = runs.get(name, (0, 0))
            runs[name] = (total_ns + ns - ns0, total_count + count - count0)
    print("Threads with the most CPU:" + ("  (runs a second, mean run)" if runs else ""))
    for name, used in sorted(by_thread.items(), key=lambda item: -item[1])[:12]:
        line = f"  {name:18} {percent(used):5.1f} %"
        if name in runs and runs[name][1] > 0:
            ns, count = runs[name]
            line += f"  {count / seconds:7.0f} /s  {ns / count / 1000:6.0f} us"
        print(line)

    pss = [(t["at"], t["TOTAL PSS"] / 1024) for t in window if "TOTAL PSS" in t]
    if pss:
        settled = [(at, mb) for at, mb in pss if at - first["at"] >= args.settle]
        print(f"PSS: {pss[0][1]:.0f} MiB at the start, {pss[-1][1]:.0f} at the end, "
              f"{max(mb for _, mb in pss):.0f} at most; after {args.settle:.0f} s it changes "
              f"{slope(settled) * 60:+.2f} MiB a minute")
        for key in ("Native Heap", "Java Heap"):
            if key in first and key in last:
                print(f"  {key}: {first[key] / 1024:.0f} -> {last[key] / 1024:.0f} MiB")

    statuses = [t["status"] for t in window if "status" in t]
    if statuses:
        print(f"Thermal status: {statuses[0]} at the start, {statuses[-1]} at the end, "
              f"{max(statuses)} at most")
    if "battery" in first and "battery" in last:
        print(f"Battery: {first['battery']:.1f} -> {last['battery']:.1f} C")
    for name in sorted(set(first["temps"]) & set(last["temps"])):
        print(f"  {name:18} {first['temps'][name]:5.1f} -> {last['temps'][name]:5.1f} C")


if __name__ == "__main__":
    main()
