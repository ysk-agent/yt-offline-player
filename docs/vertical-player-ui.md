# Vertical player UI — corrected layout (draft for approval)

Status: draft, not implemented. Written 2026-11-29 evening, from the
"横長動画 プレイヤー UI 改善" side chat. Nothing here is decided until
Yosuke approves it; the plan-before-code rule applies.

## The principle, in Yosuke's words

- The discussion is about players in general, not YT Offline only:
  "いやyt offlineの話ではなく一般的に全てのプレイヤーが無駄が多すぎる"
- Scope narrowed to landscape video held vertically:
  "横長を縦画面で持ったときの話ね"
- YouTube putting the video at the top is cognitive dissonance:
  "youtubeは動画を上の方に配置するがこれも認知的不協和
  userは頻繁に更新されるコンテンツは画面中央より下に配置されることを期待する"
- A player needs no chat: "プレイヤーではチャットは必要ない"
  (Chat was mentioned only as an example of where the
  "frequently updated things go below" expectation is learned, not as
  a player feature.)

## Correction to the earlier proposal

An earlier draft in that chat put the video fixed at the top and a
synchronised panel below it. That repeats YouTube's error and is
withdrawn. The corrected grammar is: **layers are ordered top to
bottom by update frequency, slowest first.**

- Chat, comments and recommendations are not in the player at all.
  The player is a closed tool for one video; only things belonging to
  that video's own timeline stay.

## Corrected layout (portrait, 16:9 video on a ~19.5:9 phone)

Video at full width is ~26% of screen height. Draft proportions,
to be confirmed against a real device:

| Zone | Height | Content | Update frequency |
| --- | --- | --- | --- |
| 1. Stable context, above centre | ~45% | Title, channel, date, whole-video chapter map, where-you-are in the video and in the queue | Slowest — changes per chapter at most |
| 2. Video, below centre | ~26% | The video itself, full width | Fastest — every frame; also near the thumb |
| 3. Subtitles + controls, bottom | ~29% | Subtitle text in sync with playback, then seek / play / prev / next / speed / audio-only / PiP in one row | Subtitles second-fastest; controls answer input immediately |

No zone is filled with a feed. The top 45% must be low-frequency
information (chapter-level), not recommendations or comments.

## What changes from the current `PlayerScreen.kt` (v0.1.4)

Current portrait layout, verified in code 2026-11-29:

- Title + channel row at the top, video `fillMaxWidth + aspectRatio(16/9)`
  directly under it, then `controls()` in three rows (seek bar, play row,
  direction + speed row), then the permanent explanatory line
  "戻る・ホーム・画面消灯でも再生は続きます（バックグラウンド再生）".
- The remaining ~45% below that is blank background.

Changes in this draft:

1. Move the video down: context zone on top, video below centre,
   subtitles + one-row controls at the bottom.
2. Collapse controls to one row (seek bar above it, as now, but no
   second row for direction/speed — direction and speed join the
   single row, or move into a compact overflow; exact placement is
   an open decision, see below).
3. Delete the permanent explanatory line. It is stable text occupying
   the most frequently-updated zone.
4. Delete nothing from PiP: PiP keeps its bottom bar + remaining/total
   time and its speed / minimise actions (v0.1.3–v0.1.4 behaviour).
5. Landscape is out of scope for this draft. The v0.1.4 landscape
   full-screen layout stays as-is.

## Honest gaps — what this layout needs but the app does not have yet

- **Chapter map:** the top zone's main content. Local MP4s carry
  `meta.json` (title, channel, date) but no chapters today, so a
  chapter map cannot be drawn yet. Until chapter data exists, the
  top zone can show title / channel / date / duration and a
  whole-video position map (progress + queue position). Do not fake
  chapters.
- **Subtitles:** the bottom zone's main content. The player has no
  subtitle source today (no subtitle track in the local MP4s, no
  subtitle fetch wired in). Until one exists, the subtitle area
  stays empty or shows the current time / chapter label — it must
  not be filled with recommendations to "use the space".
- Both gaps are data work, not layout work, and each needs its own
  decision before implementation.

## Open decisions (Yosuke's call)

1. Proportions: is top ~45% / video ~26% / bottom ~29% right, or
   should the context zone be slimmer and the video larger?
2. Controls in one row: which items stay visible (prev / play /
   next / time / speed / audio-only / PiP / direction) and which
   move to an overflow?
3. Does the top zone's position map show the queue (next videos),
   or only this video's chapters/progress? The earlier "next up"
   list idea belongs here if anywhere — it must not become a
   recommendations feed.
4. First implementation target: this layout in YT Player only, or a
   standalone sample first? A standalone HTML sample is saved next
   to this file (`vertical-player-ui-sample.html`) so the proportions
   can be judged without building the app.

## Sample

`vertical-player-ui-sample.html` — a phone-frame mock (390×844)
of the corrected layout, in the yt-client palette (BG #0B0B10,
SURFACE #17171F, TEXT #F5F5F7, MUTED #B9B9C4). Dummy title /
channel / chapters / subtitles only; it proves proportions, not
playback.
