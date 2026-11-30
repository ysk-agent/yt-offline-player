# UX Research Adoption Plan — v0.1.8 and beyond

Status: presented to Yosuke 2026-11-29. On 2026-11-29 23:23 he
instructed that while adb + WiFi are connected, work proceeds
without asking for confirmation — v0.1.8 and v0.1.9 are being
implemented as planned. The v0.2.0 candidates remain his pick.

Sources (UX research track, side chat 6b655578, handed over
2026-11-29 23:16 JST):

- Batch 1 — broad streaming-player UX survey:
  ~/workspace/yt-player-ux-research/batch-1.md
  (full report: ~/workspace/research_notes/
  streaming-player-ux-survey-20261129-1402/report.md)
- Batch 2 — cinejoy.pk live inspection:
  ~/workspace/yt-player-ux-research/batch-2-cinejoy.md

## Constraints carried over (unchanged)

- Portrait layers ordered top→bottom by update frequency,
  slowest first; frequently updated content below centre.
- No chat, comments, or recommendation feed in the player.
- PiP keeps at most 3 custom actions (already used: play/pause,
  speed, minimize). This plan adds nothing to PiP.
- Explicit signals are stored as data (event log) and their
  effect must be visible immediately.
- No new permissions, no network. Everything below works off
  data already on the device (positions, event log, tags).

## v0.1.8 — Make signals legible; make the library reachable

Theme: batch 1's key finding is that almost no major service
shows the effect of an explicit signal. v0.1.6/v0.1.7 built the
log; this version makes the log's effects visible, and fixes
basic reachability in a 50+ item library. All small items.

1. **Ends-at clock time** (batch 2). Zone 1, next to the
   existing "-remaining / total" readout: "終了 2:08" style.
   Projected end = now + remaining / speed, so it is stable
   while playing and only moves on pause / seek / speed change
   — a slow-zone value by construction. Player screen only;
   the PiP chip keeps -remaining / total.
2. **Visible effect for like** (batch 1 #4). The zone-1 like
   row shows the library-wide liked count once anything is
   liked ("like済み · 全体で n 件"). Rows already show hearts;
   the tag chips already update instantly because they are
   derived from the log. This closes the loop for like.
3. **Tag filter in the library** (batch 1 #4 "filterable tags";
   batch 2's provider-chips pattern). A chip row listing the
   tags actually present in the library (manual + auto, from
   the event log). Selecting one filters the list; the player
   queue follows the filtered list, exactly as the channel
   filter already behaves. This is what makes tagging *do*
   something visible.
4. **Title search in the library** (batch 2's episode search,
   mapped to a flat library). A search field above the list,
   filtering by title / channel text, AND-combined with the
   channel and tag filters. Deliberately unlike cinejoy's
   search: no duplicates (one row per file), filters stay
   active and visible.
5. **Play Random** (batch 2). A "ランダム" entry in the
   library header: opens a random item from the currently
   visible (filtered) list, with that list as the queue.
   A finite-library入口 that needs no recommendation system.

## v0.1.9 — Gestures and chrome lifecycle

Theme: batch 1's other headline — gestural control of the
current video. All three items live on the video surface, so
they ship together and are tested for conflicts together.

6. **Double-tap ±10s seek with cumulative pill** (batch 1 #2).
   Left third = back, right third = forward; repeated taps
   accumulate (+10, +20, …) and a pill over the video shows
   the accumulated total and direction. Single tap never
   pauses (portrait controls are persistent layout, not
   chrome; in landscape a single tap toggles chrome, item 7).
   No double-tap = like anywhere (the research's collision
   warning).
7. **Landscape chrome lifecycle** (batch 1 #10). The landscape
   overlay controls fade ~3 s after the last interaction; a
   tap on the video reveals them without pausing; they never
   hide while paused or while scrubbing. Portrait is
   unaffected (its controls are not overlaid on the video).
8. **Long-press temporary 2x** (batch 1 #6). Press-and-hold
   on the video plays at 2.0x while held, with a small banner
   ("2x — 長押し中"); releasing restores the persisted speed.
   Kept visibly distinct from the persistent speed setting.
   If it fights item 6 in testing, this is the one that drops.

## v0.2.0 candidates — bigger lifts, pick after v0.1.9

9. **Continue-watching shelf** (batch 1 #1). In-progress
   items grouped at the top of the library (position bars
   already exist), each with: resume, reset position (leaves
   the shelf), mark watched. The research's graveyard warning
   is binding: the actions ship with the shelf, not after it.
   Mark-watched needs a watched state — derive it from a new
   explicit event, not from position alone (an ended video's
   position is currently reset to 0 by autoplay).
10. **Queue sheet** (batch 1 #8). Tapping the zone-1 "次:"
    row opens the queue: upcoming items, drag to reorder,
    remove by swipe, autoplay on/off at the sheet header.
    With autoplay on, the transition gains a short countdown
    with Cancel / Play Now. Tradeoff to accept explicitly:
    this softens today's instant autoplay.
11. **Per-channel speed memory** (batch 1 #5). The last speed
    used on a channel is remembered and re-applied when a
    video from that channel opens; the global speed remains
    the fallback. The numeric speed button stays always
    visible (already true since v0.1.3).
12. **Thumbnail preview while scrubbing** (batch 1 #7,
    without chapter ticks). A frame at the scrub position
    above the seek bar (MediaMetadataRetriever, throttled,
    cached per video). Chapter ticks stay blocked — there is
    no chapter data.

## Blocked on a data decision (unchanged from the UI draft)

- Transcript ⇄ Chapters ⇄ Queue tabs in the portrait surplus
  (batch 1 #3) and chapter ticks: both need a subtitle /
  chapter source. The downloader would have to start writing
  subtitles / chapter metadata into meta.json. The queue part
  alone is covered by item 10's sheet.
- Subtitle appearance sheet (batch 1 #13): same blocker.

## Later / unranked

- Sleep timer incl. end-of-video (batch 1 #14): cheap and
  plausible, but low value for short downloaded videos;
  revisit if background listening grows.
- Swipe brightness / volume (batch 1 #12): the video surface
  is already carrying items 6–8; revisit after gesture
  testing settles.
- Video zoom Fill / Stretch (batch 2): 16:9 content on a
  19.5:9 portrait-held screen letterboxes inside zone 2
  anyway; landscape fill would crop. Low value.
- Trim silence (batch 1 #15): high cost, defer indefinitely.

## Not adopting

- Volume boost 100–600% (batch 2): loudness processing is a
  rabbit hole for a local player; the system volume suffices.
- Per-channel "mark all watched" (batch 2's season action):
  per-item mark-watched (item 9) first; bulk actions follow
  the same caution as the deferred bulk-delete design.
- Playlists as a separate list system (batch 2's My List):
  tags + tag filter (item 3) are this app's list mechanism
  for now; a second system would split the signal data.
- Everything on batch 2's do-not-copy list: logo-image
  titles, unfiltered duplicate search, infinite scroll that
  loses your place, icon-only unlabeled buttons, a player
  page with no next/previous path (we already have both).

## Order and gating

v0.1.8 → v0.1.9 → (feedback) → pick from v0.2.0 candidates.
Each version follows the established cycle: implement, CI,
APK signature/size verification, release, device check.
Nothing here changes PiP, the event-log schema, or the
v0.1.5 zone geometry.

## Addendum (2026-11-30): direct instructions during the cycle

- v0.1.10 — audio-only / PiP buttons moved into the left
  thumb's arc (~20-30% in from the left edge; the very edge is
  hard to operate). Direct instruction from Yosuke.
- v0.1.11 — slide-to-seek on the video itself (direct
  instruction), absorbing the thumbnail-preview candidate:
  a horizontal drag seeks with a HUD (frame at the target,
  target time, signed delta) and commits on release; the
  same frame HUD serves seek-bar scrubbing. Gesture split:
  movement claims the gesture (horizontal = slide, vertical
  = dead), a stationary ~350 ms press boosts, taps and double
  taps unchanged. Sensitivity: full width = 25% of duration,
  clamped to 30-300 s per full width. No vertical slide.
- The v0.2.0 candidates proceed in the UX track's order
  (shelf + mark watched + reset, queue sheet, per-channel
  speed); Yosuke delegated the ordering on 2026-11-30.
- v0.2.0 — the shelf candidate: DB v3 (lastPlayedAtMs,
  watched); finishing a video marks it watched; the library
  leads with a 続きから shelf (recent first) whose cards carry
  視聴済み / 最初から actions.
- v0.2.1 — the queue-sheet candidate: the player's live order
  is shown in a sheet (drag-handle reorder, swipe to remove,
  tap to jump), edits go straight to the timeline and the
  service persists the queue across process death (restored
  paused on service start; the mini bar reopens with the live
  order). Autoplay becomes a 10 s countdown card in the last
  second of a video (armed only after the video is well into
  its body; 今すぐ再生 / キャンセル), with the toggle on the
  sheet's header, persisted, default on.
- v0.2.2 shipped candidate 3, per-channel speed memory
  (batch 3 H3). The playback service owns it: a user-chosen
  speed (speed button, PiP action, long-press boost) is
  recorded globally and under the current channel; on a
  media-item transition a channel with a memory starts at
  its remembered speed, applied without recording (the
  application is not a user choice). Channels without a
  memory keep the current speed. The long-press boost
  layers on top as before — its restore returns to the
  channel's speed.

## Addendum 2026-11-30 (v0.2.3): media notification actions

Direct instruction from Yosuke (2026-11-30): the media
notification (and, by construction, the lock-screen media
controls) gains two custom session actions — enter PiP, and
cycle the playback speed with the current rate in the
button's label. The notification keeps prev / play-pause /
next alongside them (five actions total). PiP entry from
the notification goes through the living PlayerActivity
when there is one; from the background, the service brings
the activity forward with an enter-PiP extra and it enters
PiP as it resumes.

## Addendum 2026-11-30 (v0.2.4): silence skipping, shorter countdown

Direct instruction from Yosuke (2026-11-30): autoplay to
the next video feels slow; add silence detection and
tighten the transition. The player now runs Media3's
SilenceSkippingAudioProcessor in the audio sink: silent
stretches of 1.5 s or more collapse, so a video's silent
tail no longer plays out before the next item starts (and
dead air inside talk videos tightens as a side effect).
The toggle sits in the queue sheet next to the autoplay
toggle, persists, and defaults to on. The autoplay
countdown also shortens from 10 s to 5 s — the cancellable
countdown stays, it just waits less.
