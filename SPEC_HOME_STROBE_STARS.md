# SPEC — Home screen strobes and starfield (live wallpaper)

**Status:** implemented, **not yet compiled or device-verified** in this environment.
**Extends:** `SPEC_HOME_WALLPAPER_RINGS.md` (same wallpaper engine, same capture).
**Created:** 2026-12-01

## 1. Goal

Add two canvas-only effects to the Metrolist live wallpaper:

- **Snare strobes** — brief white flashes in the gaps between widgets, on snare hits only.
- **Starry night** — faint deterministic stars that twinkle and brighten with cymbal/hat energy.

No second `Visualizer`, no new permission, no room schema change. Everything reads the
existing `CoverBassPulse` singleton already shared by `Player` and the wallpaper.

## 2. Research behind the signal choices (no guesswork)

| Decision | Source |
|---|---|
| Snare body **150–250 Hz** | iZotope EQ cheat sheet ("fundamental around 150–250 Hz"); Ali Jamieson's spectral analysis of four breakbeat snares (fundamentals 150–210 Hz); tonal.fm (shell 150–250 Hz) |
| Snare crack **2–4 kHz** | iZotope ("2–3.5 kHz attack and cut"); tonal.fm ("wire snap 2–10 kHz"); Isolate Audio ("3–5 kHz crack") |
| Hi-hat has **no fundamental**, energy 3–15 kHz | Vitric ("no single fundamental; 3–15 kHz"); Musical U ("300–3000 Hz dominant, up to 10–17 kHz"); Ableton frequency chart (closed hat 3–15 kHz) |
| Requiring body energy rejects hats | Hi-hat high-pass guidance: "nothing useful below 300 Hz in a hi-hat mic" (Buchert Audio) |
| **Spectral flux** = sum of positive bin-wise spectral differences | Dixon, *Onset Detection Revisited* (DAFx 2006); Böck et al. (DAFx 2013) |
| **Adaptive local-mean threshold** + local peak + refractory period | ISMIR 2012 onset-detection evaluation; Dixon 2006 |
| FFT bin *k* = `k·Fs / captureSize`; bytes `fft[2k]`/`fft[2k+1]` are signed real/imaginary | Official Android `Visualizer` / `getFft(byte[])` documentation |

Implementation uses the callback's `samplingRate` (Hz), so it does not assume 44.1 kHz.

## 3. Implementation

### `ui/player/CoverBassPulse.kt`
- `onFft(fft, samplingRate)` now also calls `analyzeSnare(...)`.
- Converts all FFT bins once per capture (`sqrt(re²+im²)/128`, signed bytes) into
  `magnitudes`, keeps `previousMagnitudes` for the next frame.
- Snare detection: half-wave-rectified spectral flux over the 2–4 kHz crack band,
  divided by a one-pole rolling mean; gated by 150–250 Hz body and 2–4 kHz crack
  energy; hysteresis (arm > 0.55, re-arm < 0.2) and a **340 ms refractory period**
  (photosensitivity cap: ≤ ~3 flashes/s).
- Exposes `snareEnv`, `snareCount`, `sparkle`. `sparkle` is the smoothed 6–12 kHz
  magnitude used by the stars.
- `advanceFrame` decays `snareEnv` (200 ms) and eases `sparkle` (120 ms attack /
  400 ms release) at display rate. The existing monotonic `lastAdvanceNs` guard
  prevents the Compose driver and the wallpaper driver from double-decaying.

### `wallpaper/HomeEffects.kt` (new)
- `STROBE_ANCHORS`: eight **normalised** positions in the empty bands of the measured
  four-widget layout. Only one anchor flashes per onset; the index rotates.
- `stars(width, height, songId)`: 64 deterministic stars seeded by surface size +
  song id, cached, so no random work happens on the 60 fps path.

### `wallpaper/MetrolistWallpaperService.kt`
- `renderFrame` now draws stars then strobes **before** the AGSL/hardware-canvas
  early return, so they still render on API < 33 / software canvas.
- `driveAudio` tracks `starAlpha` (slow 400 ms fade) and `strobeAlpha` (220 ms
  release), and returns `null` only when rings, stars, and strobes are all faded.

### Settings / strings
- New DataStore keys: `HomeRingStrobeEnabledKey` (default **false**),
  `HomeRingStrobeIntensityKey` (default 0.4, range 0.25–0.6),
  `HomeRingStarsEnabledKey` (default **true**).
- `AppearanceSettings`: two switches + a brightness slider with a seizure warning.
- All strings added only to `values/metrolist_strings.xml`.

## 4. Safety

- Strobes are **off by default**, small (radius ≈ 1.2% of the short screen side),
  brief (220 ms release), capped at ~3/s, and never exceed 0.6 alpha.
- Settings UI shows `home_ring_strobe_warning` (flashing lights can trigger seizures).
- Gate reuse: nothing draws unless the rings' own gate is open and audio is active.

## 5. Verification plan (pending SDK/device)

1. `./gradlew :app:assembleFossDebug` — blocked here: `local.properties` points to a
   Windows SDK path and no Android SDK / `android.jar` exists in this Linux container.
2. `:app:testFossDebugUnitTest`.
3. On device (`adb logcat -s MetrolistWallpaper CoverBassPulse`):
   - kick-only track → rings pulse, `snareCount` stays flat, no flashes;
   - snare-heavy track → `snareCount` climbs, one small flash per hit;
   - hi-hat/cymbal-only track → `sparkle` rises (stars brighten), `snareCount` stays flat;
   - pause / hide / mute / cast → rings, stars and strobes all fade to black;
   - API < 33 or software canvas → stars/strobes still visible, no crash.
4. Battery check with the app backgrounded for 30 min.
