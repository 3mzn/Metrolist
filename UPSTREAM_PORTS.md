# Upstream features since v13.6.3 — port tracker

Full inventory of major upstream Metrolist features shipped since v13.6.3
(13.7.0 on the old app, then the v14 multiplatform rebuild).
**[queue]** = selected for porting to this fork, in order.
Status markers: not in fork / approx (fork has its own or older version).

## Your port queue

1. **#4 Mix (DJ playlist blending)** — in progress / next up
2. **#5 Whole-song caching while playing + buffered progress**
3. **#18 Wrapped upgrades** (fork has an older Wrapped)
4. **#20 Downloaded/liked filters + richer Library sorts**
5. **#21 Playlist suggestions suite**
6. **#22 Playlist search / add from likes+history / batched edits**
7. **#43 Improved widgets** (new widgets as extras / update existing;
   partner widget untouched)
8. **#45 Podcast upgrades**
9. **#50 Performance bundle (easy + medium ports)** — small upstream perf
   commits cherry-picked/adapted; see plan file section. Independent of
   feature ports; can land any time.

Dropped / deferred decisions:

- #23 Collaborative playlists: **no upstream port** — fork keeps its own
  Firestore engine (`social/SharedPlaylistRepository.kt`).
- #46 InnerTubeX: fork already uses it (pin `v0.1.2`); **upgrade deferred**
  until explicitly requested.

## Master list

1. Multiplatform rebuild: Android + Desktop + iOS, Material 3 Expressive redesign, new player layouts (14.0) — not in fork, Android-only by design
2. Spotify Canvas (14.0) — fork has its own no-login version
3. Music videos incl. 1440p (14.0/14.1) — fork has video covers only
4. **[queue]** Mix (beta): DJ-style crossfade blending for playlists (14.2.1) — not in fork (plain crossfade only)
5. **[queue]** Whole-song caching while playing + buffered progress (14.2) — approx in fork
6. Auto-resume playback on launch (14.1) — not in fork
7. Progressive-stream fallback when playback fails (14.x) — not in fork
8. Crossfade shows incoming song as it starts (14.2) — fork approx
9. Player polish pack: cover-swipe carousel, morphing buttons, predictive-back collapse preview, monochrome controls, customisable bottom-button order, hide-AI-songs filter, Previous→Like swap, SoundProof skip, podcast skip-keys (14.x) — mostly not in fork
10. Fullscreen lyrics with backdrop blur + persistent side lyrics (14.2) — not in fork
11. Lyrics: priority engine, MLX format, new providers, word-animation styles, editor, settings, clear-fetched, search-online — ported in 15.2.0
12. Zemer lyrics provider (13.7) — skipped on purpose
13. Kilo AI keyless translation (14.1) — fork uses OpenRouter/DeepL approx
14. Glyphmind romanization + local language detection (14.x) — fork approx older version
15. AI translation without an account (14.2) — fork approx
16. Lyrics story/square share cards (14.x) — fork approx share-as-image
17. Active-lyric-above-artwork (14.x) — removed from fork at owner request
18. **[queue]** Wrapped yearly recap with shareable cards (14.1) — fork has older version
19. Statistics upgrades: Last.fm plays, sorts by listening time/date/duration, galleries (14.1/14.2) — fork approx
20. **[queue]** Downloaded/liked Library filters + richer sorts (14.2) — not in fork
21. **[queue]** Playlist suggestions, hide-recommendations setting, classic-recommendations opt-in (14.x) — not in fork
22. **[queue]** Playlist search, add from likes/history, background batched edits (14.2) — not in fork / approx
23. Collaborative playlists (upstream, new) — **dropped**: fork keeps its own engine, nothing ported
24. Added songs play before upcoming queue (new) — not in fork
25. Import distinguishes song versions, BitChord Replay import (14.2) — not in fork
26. Playlist insert-position option (13.7) — fork approx
27. Choose Home sections, reorder Speed Dial pins (14.2) — not in fork
28. Search suggestions while typing, long-press menus, open Spotify/Apple links from search (14.2) — not in fork
29. Music recognition upgrades: device-internal audio, YouTube AI labels (14.2) — fork approx
30. song.link share format, diacritic-insensitive local search (14.2) — not in fork
31. Offline mode: whole-app off-network (new) — not in fork
32. Album/playlist auto-download opt-in split, cancel-all confirm (14.2) — fork approx
33. Scheduled automatic backups (14.1) — not in fork
34. Share backup via share sheet, export v13 recovery copy (14.2) — not in fork
35. Backup merge into current library (new) — fork is replace-only
36. Foreign/compatible backup imports (14.0+) — fork approx
37. ListenBrainz scrobbling (14.0); Sonosphere + teal.fm, custom server, unified switch (14.2) — fork is Last.fm-only
38. Discord RPC redesign (14.x) — fork older approx
39. Opt-in MCP server (14.2) — not in fork, niche
40. Cast without Play Services + FCast + DLNA + Sonos (14.0/14.2), Sendspin/Music Assistant (new) — fork Google Cast only approx
41. Device Connect: control/follow other devices, followed device in media controls (14.0+/new) — fork has Listen Together approx
42. Android Auto: search + queue + up to 10 pinned playlists (14.2) — fork approx older
43. **[queue]** Widgets: Expressive widget + Music widget revamp (14.1) — fork has own widgets; partner widget must stay untouched
44. Android TV improvements: pause-on-leave, remote navigation (14.x) — not in fork / N/A
45. **[queue]** Podcast upgrades: save signed-out, episode search, mark-as-played, SponsorBlock skipping (14.1/14.2) — not in fork
46. Networking via InnerTubeX + automatic client fallback + per-song rollover (13.7) — fork already on InnerTubeX (pin `v0.1.2`); upgrade deferred
47. Unified in-app update prompt (13.7); nightly opt-in, root/Shizuku install (14.1) — fork has own updater
48. Refresh-rate selection, density presets, predictive-back everywhere (14.x) — not in fork
49. Desktop-only and iOS-only features — N/A for fork
50. **[queue]** Performance bundle: token idle timeout (`eda11367b`), startup/rebuffer thresholds (`2c28bb909`), deferred artwork normalization (`bf49f6fd0`), startup sync-work reduction (`07c3cc8ed`), buffered extractor reads (`1ab2a90e8`), cached-song counterpart skip (`016a9f11d`), legacy-audio byte-read avoidance (`5e576fee1`), signed-out PO-token skip (`e817ad261`), free-account PO-token skip (`cb7bfa91b`), carousel prefetch limit (`8847f7386`), recomposition/repaint stop (`73aa21a0c`) — not in fork; easy/medium ports only, big UI/Home/playback rewrites deferred
