# Performance measurements

Measured locally on 2026-12-13, Linux x86_64. These are artifact and component measurements. Whole-app RAM, peak RSS, battery, and CPU improvements were not measured. Temporary evidence paths refer to the development machine.

| Measurement | Before | After | Difference |
| --- | ---: | ---: | ---: |
| Android release APK | 14,857,028 B | 3,597,218 B | -11,259,810 B (-75.79%) |
| Linux image, native strip only, same copied image | 152,033,014 B | 143,876,014 B | -8,157,000 B (-5.37%) |
| Linux image, standard stripped vs final joined release | 143,881,756 B | 126,203,139 B | -17,678,617 B (-12.29%) |
| All JARs in those two Linux images | 40,288,665 B | 22,617,514 B | -17,671,151 B (-43.86%) |
| Image cache maximum, 512 MiB test heap | 134,217,728 B | 25,165,824 B | 128 MiB to 24 MiB capacity |
| Allocated bytes for one 8 MiB download | 17,006,112 B | 8,585,568 B | -49.51% |
| MPV native CPU, median per 12-second trial | 0.4611 s | 0.2610 s | -43.40% in this probe |

## Artifact sizes

The final Linux image, desktopApp/build/compose/binaries/main-release/app/YaWave, contains **126,203,139 B across 103 regular files**, including the launcher, resources, native libraries, and bundled JVM. Its merged app JAR is 22,507,391 B; the remaining 110,123 JAR bytes are the JVM's lib/jrt-fs.jar. The standard stripped image under binaries/main/app/YaWave has 190 regular files. Neither image has symlinks. Sums include file lengths, excluding directory entries, filesystem allocation overhead, installer compression, external MPV, and user caches.

Evidence: /tmp/yawave-strip-e47ego44/result.json records 28 ELF files stripped with strip --strip-unneeded. /tmp/yawave-release-size-summary.json records the standard image above and an **earlier unjoined release experiment** of 126,044,420 B, not the final release size. The original snapshot in /tmp/ya-wave-perf-before/metrics.json was 152,031,149 B. Its 25,828,010 B difference from the final image includes intervening builds; the same-copy comparison isolates stripping. Do not add percentages from different baselines.

APK evidence: /tmp/ya-wave-perf-before/androidApp-release.apk and androidApp/build/outputs/apk/release/androidApp-release.apk. Build comparable artifacts, then measure from the repository root:

~~~sh
./gradlew :androidApp:assembleRelease :desktopApp:createDistributable :desktopApp:createReleaseDistributable
python3 - <<'PY'
from pathlib import Path
import zipfile
apk = Path('androidApp/build/outputs/apk/release/androidApp-release.apk')
with zipfile.ZipFile(apk) as archive:
    dex = [entry for entry in archive.infolist() if entry.filename.endswith('.dex')]
    print('APK bytes:', apk.stat().st_size)
    print('DEX bytes:', sum(entry.file_size for entry in dex))
    print('compressed DEX bytes:', sum(entry.compress_size for entry in dex))
for variant in ('main', 'main-release'):
    root = Path(f'desktopApp/build/compose/binaries/{variant}/app/YaWave')
    files = [p for p in root.rglob('*') if p.is_file() and not p.is_symlink()]
    print(variant, 'files:', len(files), 'bytes:', sum(p.stat().st_size for p in files),
          'JAR bytes:', sum(p.stat().st_size for p in files if p.suffix == '.jar'))
PY
~~~

## Cache and download allocation

ImageMemoryBudgetTest compares the old 25% heap limit with min(8% heap, 24 MiB). This is maximum cache capacity, not memory reserved at startup or measured process memory. DownloadBufferAllocationTest uses a Ktor mock response with an 8,388,608 B payload and matching Content-Length. After one warmup, it measures the current thread's ThreadMXBean.getThreadAllocatedBytes delta around the download. This measures allocation volume on that thread, not peak live memory or network performance. StreamingDownloadTest covers unknown/inaccurate lengths and cancellation.

~~~sh
./gradlew :shared:jvmTest --tests '*ImageMemoryBudgetTest' --tests '*DownloadBufferAllocationTest' --tests '*StreamingDownloadTest' --info --rerun-tasks
~~~

Original allocation evidence: /tmp/ya-wave-perf-red.log:99. Verified allocation and cache budgets: /tmp/ya-wave-perf-verified.log:247-250. Other successful runs reported 8,585,560–8,585,608 allocated B. Removing unused plain lyrics reduces cache retention structurally, but no successful before/after retained-memory measurement was preserved, so no numeric LRC saving is claimed.

## MPV CPU probe

/tmp/yawave-native-filter-cpu-long.txt records alternating trials: beat tap [0.5114, 0.3308, 0.4611], capture disabled [0.2722, 0.2438, 0.2610] CPU seconds. The probe plays 12 seconds of a synthetic 80 Hz mono WAV through --ao=null. It measures child-process user + system CPU including startup, excluding JVM parsing/pacing, UI/GPU work, and a real audio device. Three trials have substantial variance; this does not establish whole-app CPU savings. Reproduce with Python 3 and MPV (local version: 0.42.0):

~~~sh
python3 - <<'PY'
import array, math, re, resource, statistics, subprocess, tempfile, wave
from pathlib import Path
source = Path('shared/src/jvmMain/kotlin/com/yawave/app/audio/AudioPlayer.jvm.kt').read_text()
section = source.split('private const val MPV_BEAT_TAP_FILTER =', 1)[1].split('internal fun', 1)[0]
beat_filter = ''.join(re.findall(r'"([^"\n]*)"', section))
with tempfile.TemporaryDirectory() as directory:
    wav = str(Path(directory) / 'tone.wav')
    samples = array.array('h', (int(12000 * math.sin(2 * math.pi * 80 * i / 48000))
                                for i in range(48000 * 14)))
    with wave.open(wav, 'wb') as output:
        output.setparams((1, 2, 48000, 0, 'NONE', 'not compressed'))
        output.writeframes(samples.tobytes())
    base = ['mpv', '--no-config', '--no-video', '--no-terminal', '--ao=null',
            '--audio-format=float', '--audio-channels=auto-safe',
            '--audio-normalize-downmix=no', '--audio-pitch-correction=no',
            '--audio-swresample-o=resampler=soxr,precision=28',
            '--audio-buffer=0.2', '--length=12', wav]
    results = {'beat_tap': [], 'capture_disabled': []}
    for trial in range(3):
        for label, filters in [('beat_tap', ['--af=lavfi=[' + beat_filter + ']']),
                               ('capture_disabled', [])]:
            before = resource.getrusage(resource.RUSAGE_CHILDREN)
            subprocess.run(base + filters, check=True, stdout=subprocess.DEVNULL,
                           stderr=subprocess.DEVNULL)
            after = resource.getrusage(resource.RUSAGE_CHILDREN)
            results[label].append(after.ru_utime + after.ru_stime - before.ru_utime - before.ru_stime)
    for label, values in results.items():
        print(label, 'CPU seconds:', values, 'median:', statistics.median(values))
PY
~~~

## Desktop release regression checks

Release keeps ProGuard shrinking with `optimize.set(false)`: enabling optimization reproduced a JVM `VerifyError` in Okio during actual HTTPS requests. `joinOutputJars.set(true)` shortens the launcher classpath; separate JARs reproduced a pre-JVM native launcher crash from a long installation path. Preserve the targeted service/reflection rules in `desktopApp/proguard-rules.pro` and test the packaged image with its bundled JVM.

/tmp/yawave-joined-release-build.log records the joined build; /tmp/yawave-joined-smoke.log records passing verified TLS/JSON, auth/settings serialization, Coil/Ktor services, Skiko rendering/Unicode, and MPV JSON IPC play/pause/seek/stop/release. Playback used null audio output. The full shared JVM suite passed **332 tests, 0 failures, 0 errors, 0 skipped**, using a genuine local app.asar for asset tests; its temporary symlink was removed afterward. These checks cover exercised paths, not every feature or platform. The actual release RPM build passed: `desktopApp/build/compose/binaries/main-release/rpm/ya-wave-1.0.0-1.x86_64.rpm` is 48,816,843 B, and `rpm -qpl` confirmed the launcher and merged JAR among 127 entries. Release DEB/RPM task selection passed a dry run; a DEB was not built because this host lacks dpkg-deb. Windows and macOS packages were not built here. Recheck GUI launch from a long path and real audio output when changing packaging or shrinker settings.

The packaged launcher also opened a YaWave window directly from the long repository path under an isolated Xvfb/profile; see /tmp/yawave-merged-long-gui/full-launch.log. The production packaging scripts produced an AppImage of **55,695,864 B** and an Arch package of **49,356,906 B**, using the joined release image. All 103 image files extracted from each package matched the original SHA-256 hashes. The extracted AppImage's AppRun opened the GUI under Xvfb. Artifacts, package-summary.json, and the GUI smoke log are in /tmp/yawave-final-packages-AixVDYGI/. FUSE mounting, package installation, and real audio-device output were not exercised.
