# beatbridge → ESP8266: handoff report

## What already exists (do not rebuild)

```
Phone (Metrolist app, modified)
  │  UDP 9876, one 24-byte packet per FFT capture (~20/sec while playing)
  ▼
Linux: beatbridge (Rust, built, tested)   ← repo: beatbridge/
  │  UDP forward, same 24-byte packet, unchanged
  ▼
ESP8266 (your firmware)                    ← YOU BUILD THIS
  │
  ▼
LED strip
```

- **Phone side**: `app/.../ui/player/BeatStreamer.kt` in the Metrolist repo. It reuses the
  app's existing `CoverBassPulse` detectors (the same code that pulses the album cover and
  flashes the wallpaper strobes) and sends their outputs verbatim. No new detection exists
  anywhere in the chain.
- **Linux side**: `beatbridge/` in the same repo. Binary: `beatbridge/target/release/beatbridge`.
  It validates and forwards packets; it contains zero audio code.
- **Your job**: ESP8266 firmware that listens on UDP (default port **3535** — set with
  `--esp <ip>:3535` when launching beatbridge), parses the packet below, and drives the LEDs.

## The packet (24 bytes, little-endian, sent ~20×/sec while music plays)

| Offset | Type | Field | Meaning |
|--------|------|-------|---------|
| 0 | u16 | magic | always `0x4D42` (bytes `42 4D`) |
| 2 | u16 | flags | bit 0 = stillCapturing (1 while phone captures flow) |
| 4 | u32 | seq | capture counter, +1 per capture. Gaps = dropped Wi-Fi packets (normal, ignore) |
| 8 | f32 | bass | 0..1 — sustained bass level (the cover-pulse signal) |
| 12 | f32 | kick | 0..1 — kick-drum-only envelope (snaps up on kicks, ~250 ms decay) |
| 16 | f32 | onset | 0..1 — spikes to 1.0 on each kick onset, ~200 ms decay |
| 20 | f32 | snare | 0..1 — spikes to 1.0 on each snare hit, ~200 ms decay |

Example packet: `42 4D 01 00 C8 00 00 00 00 00 00 3F ...` = magic, capturing, seq 200, bass 0.5...

In C for the ESP:
```c
#pragma pack(push,1)
struct BeatPacket {
  uint16_t magic; uint16_t flags; uint32_t seq;
  float bass, kick, onset, snare;
};
#pragma pack(pop)  // sizeof == 24
```

## Semantics you can rely on

- **Rate**: packets arrive at the phone's FFT capture cadence (~20 Hz). Do not expect 60 Hz.
  Smooth/interpolate in firmware if you want smoother LED motion.
- **Idle**: if no packet arrives for >1 s, beatbridge sends exactly **one** zero packet
  (all values 0, `stillCapturing=0`, seq 0), then goes quiet. Treat `seq==0 && capturing==0`
  (or simply: no packets for 2 s) as "music stopped" → fade LEDs to idle/off. Do not freeze
  the last frame lit.
- **Values are already envelopes**: `onset`/`snare` jump to 1.0 on a hit and decay over
  ~200 ms in the phone code. You can use them directly as flash intensities.
- **Ranges**: all four floats are clamped 0..1. NaN never occurs.
- **Loss tolerance**: this is UDP on Wi-Fi; occasional drops are expected and harmless.
  `seq` lets you detect them if you care — most rendering code shouldn't.
- **Multiple senders**: beatbridge forwards from whichever phone last sent. Nothing to lock.

## Running beatbridge (for reference)

```bash
# forward phone packets (UDP :9876) to the ESP:
beatbridge/target/release/beatbridge --listen 9876 --esp <ESP_IP>:3535

# optional debugging outputs:
beatbridge/target/release/beatbridge --listen 9876 --esp <ESP_IP>:3535 --stdout
# prints "bass kick onset snare" per packet

beatbridge/target/release/beatbridge --listen 9876 --esp <ESP_IP>:3535 --tcp 9877
# JSON lines: {"seq":201,"bass":0.44,"kick":0.55,"onset":0.0,"snare":0.66,"capturing":true}

beatbridge/target/release/beatbridge --selftest
# packet round-trip tests (already passing)
```

## Suggested rendering (optional ideas, not requirements)

- `bass` → overall strip brightness (slow, sustained glow)
- `kick` → brightness pulse / segment flash on beats
- `onset` → sharp white flash overlay (decays in the data already)
- `snare` → accent color flash (e.g. alternate segment or color shift)
- `capturing==0` / silence → fade to a dim idle color over ~1 s

## Phone setup (already implemented, for your testing)

Metrolist → Settings → Appearance → "Stream beat signals over Wi-Fi" toggle ON,
set the Linux machine's IP and port 9876. Requires the cover-pulse feature's
RECORD_AUDIO permission (already requested by that toggle). Off by default;
zero cost when off.

## Latency budget (verified components)

FFT cadence up to ~50 ms + Wi-Fi ~1-10 ms/hop + beatbridge <0.1 ms + ESP render tick.
Keep your ESP render loop at 40 Hz or faster to stay in budget.
