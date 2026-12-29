# phone-measure

Measures what the library costs on an Android phone: CPU, memory and the
thermal state, with the sample app, against the same app with Media3 alone.
The proposal's pass table
([js-core-host.md](../../specs/proposals/js-core-host.md), "Measurements that
decide") gives the limits, and its results of step 2.8 are from these
scripts.

They need `adb`, a phone with USB debugging, `python3` on the computer, and
nothing on the phone but the sample.

## The sample for a measurement

Measure the release build of the sample: a debuggable APK makes ART interpret
most Kotlin code, which costs more than in an app. The release build is
shrunk with R8, signed with the debug key and profileable:

```bash
./gradlew :samples:android:assembleRelease
```

```bash
adb install -r samples/android/build/outputs/apk/release/android-release.apk
```

Before an install, go to the home screen (`adb shell input keyevent
KEYCODE_HOME`): when the sample is the top task, Android opens it again after
the update, with its last intent.

The sample's extras (CONTRIBUTING.md, "The sample in a test swarm") set each run:
`--ez p2p false` plays the same stream with Media3 alone, the baseline;
`--ez highest true` keeps both on the same rendition; `--es swarm <id>` gives
a run with a peer its own swarm.

## A run

1. Rest the phone with the sample stopped
   (`adb shell am force-stop com.novage.p2pml.sample`: a locked screen does
   not stop it) until its skin temperature is back near the value of the
   other runs (`adb shell dumpsys thermalservice`, the
   `skin` value under "Current temperatures from HAL").
2. Start the sample, for example:

   ```bash
   adb shell am start -S -n com.novage.p2pml.sample/.MainActivity --ez p2p false --ez highest true --ez panel false
   ```

   `panel false` keeps the numbers off the screen: they would add to the CPU time.

3. Sample it for 15 minutes:

   ```bash
   tools/phone-measure/sample.sh com.novage.p2pml.sample 900 run1.txt
   ```

4. Read a window, here from 2 minutes after the start:

   ```bash
   tools/phone-measure/analyze.py run1.txt --from 120
   ```

`sample.sh` records every 10 s the process's and each thread's CPU time from
`/proc`, `dumpsys meminfo`, `dumpsys thermalservice` and `dumpsys battery`. It
stops when the app's process changes. With `--all` before the package, it
also samples the app's other processes (`<package>:<name>`), which a browser
needs: Chrome's renderer and its GPU and network process do most of its
work. `analyze.py` then gives each process's share, and names a process that
ended inside the window, whose time it cannot count. `dumpsys meminfo` covers
the main process only.

`analyze.py` gives, for the window:

- the CPU of all the process's threads, in percent of one core, and by
  thread group: the JS engine (`p2pml-engine`), the library's Kotlin threads,
  WebRTC (libdatachannel and libjuice), Media3, the main thread, and the
  rest; and the threads with the most CPU, with how many times a second each
  ran and the mean time of a run (from each thread's `schedstat`). Each run
  of a thread is a wake-up: many short runs show the cost of hand-offs
  between threads;
- the total PSS at the start and end, its highest value, and how fast it
  changes after `--settle` seconds (default 120);
- the thermal status and the battery and HAL temperatures at the start and
  end. The CPU temperatures follow each moment's load; the skin and battery
  temperatures and the status are the values to compare.

## A profile

A profile shows which functions take the time. The release sample is
profileable; for Kotlin function names, compile its code ahead of time first,
and reset it after:

```bash
adb shell cmd package compile -m speed -f com.novage.p2pml.sample
```

Then, while the sample plays, record 60 s with call graphs, with the
simpleperf of the NDK (`$ANDROID_HOME/ndk/<version>/simpleperf`):

```bash
python3 app_profiler.py -p com.novage.p2pml.sample -r "-e cpu-clock -g --duration 60" -o perf.data
```

```bash
python3 report.py -i perf.data --sort comm,symbol --percent-limit 0.5
```

```bash
adb shell cmd package compile --reset com.novage.p2pml.sample
```

## Conditions

Keep every run alike: the same stream and rendition, the screen on, the phone
on USB (it charges in every run), Wi-Fi, and nobody using the phone. A call
or an alarm holds the player, and with the screen off or another app in front
the player draws no video: the sample plays on, but at another cost, so
`analyze.py` must leave such a time out (`--from` and `--to`). A peer needs a
Wi-Fi link with a short delay into the phone (KNOWN-ISSUES.md).
