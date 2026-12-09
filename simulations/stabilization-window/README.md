# Stabilization window study: what Ink's sliding window does below 20 ms

Run 2026-12-09 on the Lenovo TB370FU (HA21DQ0Z), Ink 1.1.0-alpha06. Real ink came from 2,202
marker strokes in that tablet's debug database. Stabilization level 1 maps to
`SlidingWindowModel(20, 180)`. The question was whether level 1 should be closer to raw, since other
apps' lowest setting is reportedly about 0.3–1 ms.

## Results (`results/results.json`, `results/render.png`)

All distances are in dp (page units). The stroke width is 1.5 dp.

| window | real ink stray p99 / max | jitter RMS @40 / @136 dp/s | corner cut @136 / @421 dp/s | 10 Hz tremor | red px @6× |
|---|---|---|---|---|---|
| raw | 0.002 / 0.01 | 0.126 / 0.135 | 0.000 / 0.000 | 2.97 | 0 % |
| 1 ms | 0.002 / 0.03 | 0.118 / 0.123 | 0.000 / 0.033 | 2.96 | 0.34 % |
| 2 ms | 0.002 / 0.09 | 0.110 / 0.112 | 0.000 / 0.102 | 2.95 | 0.39 % |
| 3 ms | 0.002 / 0.14 | 0.099 / 0.101 | 0.007 / 0.174 | 2.94 | 0.41 % |
| 5 ms | 0.002 / 0.20 | 0.084 / 0.083 | 0.053 / 0.323 | 2.92 | 0.41 % |
| 8 ms | 0.014 / 0.31 | 0.070 / 0.068 | 0.135 / 0.550 | 2.89 | 0.53 % |
| 10 ms | 0.029 / 0.38 | 0.064 / 0.062 | 0.186 / 0.700 | 2.87 | 0.60 % |
| 15 ms | 0.084 / 0.56 | 0.051 / 0.051 | 0.310 / 1.074 | 2.81 | 1.01 % |
| 20 ms (level 1) | 0.155 / 0.68 | 0.044 / 0.045 | 0.432 / 1.447 | 2.66 | 1.73 % |
| 40 ms (level 2) | 0.604 / 1.96 | 0.037 / 0.037 | 0.917 / 2.936 | 2.32 | 7.75 % |

- **Real ink stray**: the distance from each raw pen sample to the modelled centreline, over every
  sample of every stroke.
- **Jitter**: a straight line sampled every 4 ms with ±0.25 dp of uniform noise. The figure is the
  RMS distance of the centreline from the true line.
- **Corner cut**: a 90° V. The figure is how far the ink falls short of the apex. 136 dp/s is the
  real median pen speed and 421 dp/s the 95th percentile.
- **Tremor**: the harness behind the shipped table in `InkCodec.inputModelFor`. It reproduces that
  table exactly (2.97 / 2.66 / 2.32), which confirms this harness matches the earlier one.
- **Red px**: real handwriting ("Sign | Exponent") drawn at 6× zoom, with raw in red under the
  windowed stroke in black. The 0.3–0.4 % at 1–5 ms is anti-aliased edges, not shape.

## What it says

- **0.3 ms cannot be expressed.** `SlidingWindowModel.windowDurationMillis` is a `Long`, so 1 ms is
  the smallest window.
- **This pen samples every 2–6 ms** (mean 4.15 ms, timestamps in whole ms), at a median 136 dp/s.
  A 1–2 ms window is shorter than one sample gap. It removes 7–12 % of jitter and is otherwise raw.
  On this hardware, a "level 1" of 1 ms is level 0 under another name.
- **20 ms already barely changes real writing.** 99 % of samples sit within 0.16 dp of the line, a
  tenth of a stroke width. Its one visible cost is fast, sharp corners: it cuts 1.45 dp, about one
  stroke width, off a 90° turn at 421 dp/s.
- **5 ms is the only distinct step below 20.** It removes a third of the jitter and cuts a fast
  corner by 0.3 dp. 8–15 ms lie on a smooth line between 5 and 20.

## Reproduce

The study needs Ink's native code, so it runs as an instrumented class that is not kept in
androidTest:

```
cp simulations/stabilization-window/StabilizationWindowStudy.kt app/src/androidTest/java/com/vivenotes/ink/
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.vivenotes.ink.StabilizationWindowStudy \
  -e page 01a063ca-4db3-7d8d-a464-b6839d7dcd1d -e crop 200,535,440,605 -e scale 6 \
  com.vivenotes.debug.test/com.vivenotes.ViveNotesTestRunner
adb exec-out run-as com.vivenotes.debug cat files/stab-study/results.json > results/results.json
adb exec-out run-as com.vivenotes.debug cat files/stab-study/render.png > results/render.png
rm app/src/androidTest/java/com/vivenotes/ink/StabilizationWindowStudy.kt
```

The page id and crop name a page in that tablet's debug database. Elsewhere, drop `page`/`crop`;
the numbers still run over whatever marker ink the debug app holds.
