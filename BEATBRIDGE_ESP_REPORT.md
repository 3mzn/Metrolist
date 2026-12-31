# beatbridge → ESP8266: wiring handoff (read this first)

You are wiring an ESP8266 LED controller to an existing, **working** signal chain. The phone
and the Linux forwarder are done and verified live. Your job is only the ESP firmware:
listen on UDP, parse the 24-byte packet below, drive the LEDs. Do not rebuild or modify the
phone or Linux sides.

## The chain

```
Phone (Metrolist, modified app — DONE, shipped)
  │  UDP → Linux box, port 9876. One 24-byte packet per FFT capture, ~20/sec while playing.
  ▼
Linux box: beatbridge (Rust binary, DONE, running)
  │  UDP forward, same 24-byte packet, byte-for-byte unchanged
  ▼
ESP8266 (YOUR firmware)  ← listen here
  │
  ▼
LED strip
```

- **Phone**: `BeatStreamer.kt` reuses the app's existing `CoverBassPulse` kick/bass/snare
  detectors (the same code that pulses the album cover and flashes the wallpaper strobes)
  and sends their outputs verbatim. No detection code exists anywhere downstream of the
  phone — the four floats in the packet ARE the detector outputs, already enveloped.
- **Linux**: `beatbridge/` in the Metrolist repo (`beatbridge/target/release/beatbridge`).
  Validates and forwards; contains zero audio code. Its added latency is <0.1 ms.
- **You**: ESP8266 firmware. Listen on UDP port **3535** (the forwarder is launched with
  `--esp <ESP_IP>:3535`; if you pick a different port, that flag changes, nothing else).

## The Linux box (how to work with it)

- **Address**: `192.168.0.111` on Wi-Fi SSID `TP-Link_7B4A` (2.4 GHz). Interface `wlp3s0`,
  MAC `60:ff:9e:7b:5e:db`. Put the ESP on the **same SSID/subnet** (`192.168.0.x`).
  Give the ESP a **static IP or DHCP reservation** — the phone app's target and the
  beatbridge `--esp` flag both hardcode IPs, so a wandering ESP address breaks the chain
  silently. Suggested: `192.168.0.50`.
- **Running the forwarder** (already running for tests; restart with the ESP address):
  ```bash
  cd /home/eman/Development/musicapp/metrolist/beatbridge
  setsid nohup ./target/release/beatbridge --listen 9876 --esp 192.168.0.50:3535 \
      > /tmp/beatbridge.log 2>&1 < /dev/null &
  ```
  **Use `setsid`** — a plain `nohup … &` from an interactive/tool shell died silently once
  already (session teardown reaped it; see the bug report). This cost half a day to find.
- **Verify it's alive** before debugging anything downstream:
  ```bash
  ss -ulnp | grep 9876        # must show beatbridge listening
  tail -f /tmp/beatbridge.log # or /tmp/opencode/beatbridge-live2.log
  ```
  If `ss` shows nothing, the forwarder is dead — restart it. Do not debug the ESP against a
  dead forwarder.
- **Debug outputs** (same binary, combinable):
  ```bash
  # --stdout: prints "bass kick onset snare" per packet to stdout
  # --tcp 9877: JSON lines, e.g.
  #   {"seq":201,"bass":0.44,"kick":0.55,"onset":0.0,"snare":0.66,"capturing":true}
  # --selftest: packet round-trip tests (passing; use to sanity-check your parser)
  ```
  The `--/jso` test is the fastest way to confirm "is the phone sending?" without the ESP:
  `nc 127.0.0.1 9877` (or `-workbench`) while music plays.
- **Firewall**: none active (ufw present but `ENABLED=no`; firewalld/nftables inactive).
  No ports need opening on this box. Routers/AP isolation is the only network-layer risk;
  the chain is verified working over `TP-Link_7B4A` as-is.
- **Rebuilding** beatbridge (only if you change it — you shouldn't need to):
  `cargo build --release` in `beatbridge/`. Stdlib only, no crates to fetch.

## Packet format (the contract — 24 bytes, little-endian, ~20/sec)

| Offset | Type | Field | Meaning |
|--------|------|-------|---------|
| 0 | u16 | magic | always `0x4D42` (bytes `42 4D`) — validate, drop otherwise |
| 2 | u16 | flags | bit 0 = stillCapturing (1 while phone captures flow) |
| 4 | u32 | seq | capture counter, +1 per capture. Gaps = dropped Wi-Fi packets (normal) |
| 8 | f32 | bass | 0..1 sustained bass level (the album-cover pulse signal) |
| 12 | f32 | kick | 0..1 kick-drum-only envelope (snaps up on kicks, ~250 ms decay) |
| 16 | f32 | onset | 0..1 spikes to 1.0 on each kick onset crossing, ~200 ms decay |
| 20 | f32 | snare | 0..1 spikes to 1.0 on each snare hit, ~200 ms decay |

Example: `42 4D 01 00 C8 00 00 00 00 00 00 3F …` = magic, capturing, seq=200, bass=0.5.

ESP C struct:
```c
#pragma pack(push,1)
struct BeatPacket {
  uint16_t magic;    // 0x4D42
  uint16_t flags;    // bit0: capturing
  uint32_t seq;
  float bass, kick, onset, snare;   // each 0..1, never NaN
};
#pragma pack(pop)  // sizeof == 24
```
(On ESP8266/Arduino, `float` is IEEE754 single — matches the phone's f32 exactly. Parse with
`memcpy` from the UDP buffer; the sender is little-endian and the ESP8266 is too.)

## Semantics you can rely on

- **Rate ~20 Hz, not 60 Hz.** Packets arrive at the phone's FFT capture cadence. Interpolate
  in firmware if you want smooth LED motion between packets (the phone's own 60 fps glide is
  display interpolation and is deliberately NOT streamed).
- **Idle:** if no packet arrives for >1 s, beatbridge sends exactly **one** zero packet
  (all values 0, `stillCapturing=0`, seq 0) and then goes quiet until packets resume.
  Treat `seq==0 && capturing==0` (or simply >2 s of silence) as "music stopped" → fade LEDs
  to idle/off over ~1 s. **Never freeze the last frame lit.**
- **Envelopes are pre-shaped.** `onset`/`snare` jump to 1.0 on a hit and decay ~200 ms in the
  phone code; `kick` snaps up and glides down ~250 ms. Use them directly as intensities —
  don't re-trigger or re-envelope, or you'll double-decay and lag the beat.
- **Ranges:** all four floats are clamped 0..1 by the sender. NaN cannot occur.
- **Loss tolerance:** UDP on Wi-Fi; occasional drops are expected and harmless (next packet
  is ≤50 ms away). `seq` gaps let you count them if you care; rendering code shouldn't.
- **Latency budget:** capture cadence ≤50 ms + Wi-Fi ~1-10 ms/hop + beatbridge <0.1 ms +
  your render tick. Keep the ESP render loop ≥40 Hz to stay tight to the beat.
- **Multiple senders:** beatbridge forwards from whichever phone sent last. Nothing to lock.

## Mapping the signals to the LED (suggested — yours to design)

| Signal | Suggested use |
|--------|---------------|
| `bass` | overall strip brightness / glow (slow, sustained) |
| `kick` | brightness pulse on beats |
| `onset` | sharp white flash overlay on each kick (decay already in the data) |
| `snare` | accent flash — alternate segment, color shift, or complementary hue |
| idle (`capturing=0` / silence) | fade to dim idle color over ~1 s |

## Phone setup (done — for your testing)

Metrolist → Settings → Appearance → "Stream beat signals over Wi-Fi" ON, host
`192.168.0.111`, port `9876`. The toggle requests the mic permission the detectors need.
Off by default; zero cost when off. 15.3.11 (with a transient-network-loss tolerance fix)
is the version to test against.

## Troubleshooting ladder (in this order — a dead forwarder cost us half a day)

1. `ss -ulnp | grep 9876` on the Linux box → forwarder alive? If not, restart with `setsid`.
2. `tail /tmp/beatbridge.log` → packets arriving from the phone? (Live values moving =
   yes.) All zeros / quiet = phone not streaming (check toggle, same Wi-Fi, music playing
   with player screen or wallpaper active so captures run).
3. `nc` the TCP JSON port (`--tcp 9877`) from the Linux box → independent confirmation.
4. Manual probe: from the phone over ADB, send one packet:
   `printf '\102\115\001\000\001\000\000\000\000\000\000\077\000\000\200\076\000\000\200\077\000\000\100\077' | nc -u -q 1 192.168.0.111 9876`
   and watch for `0.5000 0.2500 1.0000 0.7500` in the forwarder log. (Validates network +
   forwarder without the app.)
5. ESP side: log raw first bytes of received UDP packets over serial; validate magic/length
   before parsing floats. Compare against `--selftest` vectors in `beatbridge/src/main.rs`.
