# Explicit signals as data — event-log draft (for approval)

Status: draft, not implemented. Written 2026-11-29 evening, from the
"横長動画 プレイヤー UI 改善" side chat. Nothing here is decided until
Yosuke approves it; the plan-before-code rule applies.

## The principle, in Yosuke's words

- "手動タグ付け(候補は機械生成、rerank済み)や自動タグの解除、likeなどを
  データとして貯めていこう"
- "tiktokやinstagramに慣れるとyoutubeはレコメンドの質が低く感じる
  一方でtiktokで少しbite contentを見るとレコメンドが一気に引っ張られてしまう"
- "どちらも明示的操作の学習が弱すぎるんだよね"

The assistant's reply in that chat agreed on the mechanism: store the
process, not just the final state; keep implicit and explicit signals
on separate axes; give explicit signals a fast path to the slow
(long-term) layer that implicit signals do not get. This file turns
that agreement into a concrete schema. First target is YT Player
(local data, Room); the same event shapes are reusable for the music
mutual-recommendation system and the content-plus-map service, which
have the same problem.

## Rule 1 — append-only events, never just a final tag list

Saving only the final tag list destroys the learning signal: whether
a tag was automatic or human-chosen, what was offered and rejected,
and what was removed. Store an append-only event log; the current
tag list is always derived from it.

Every event carries: `event_id`, `video_id` (or `work_id` in the music
system), `user_id` (local-only for now — YT Player has one user),
`ts`, `app_version`, and the event-specific fields below.

## Rule 2 — the four event types

### 1. `candidates_presented` — what the machine offered

Record the whole reranked candidate list with rank, score and model
version. Candidates never presented cannot be reconstructed later.

```json
{
  "type": "candidates_presented",
  "video_id": "abc123",
  "model": "tagger-v0.3",
  "candidates": [
    {"tag": "経済", "rank": 1, "score": 0.91},
    {"tag": "決算", "rank": 2, "score": 0.74},
    {"tag": "金利", "rank": 5, "score": 0.41}
  ]
}
```

### 2. `tag_selected` — manual tagging

Record which rank was picked, or that it was free input (no rank).
A low-rank pick or a free input is a strong teacher signal for the
reranker; a rank-1 pick is weak.

```json
{
  "type": "tag_selected",
  "video_id": "abc123",
  "tag": "金利",
  "picked_rank": 5,
  "free_input": false,
  "presented_event_id": "…"
}
```

### 3. `auto_tag_removed` — the most valuable event

Removing an auto-applied tag is an explicit hard negative:
"this tag is wrong for this video". Store it as a label, do not
just delete the tag. The tag stays removed in the derived list,
and the removal stays in the log.

```json
{
  "type": "auto_tag_removed",
  "video_id": "abc123",
  "tag": "グルメ",
  "auto_model": "tagger-v0.3",
  "position_ms": 0
}
```

### 4. `like` — separate axis from tags

Tags are objective labels about content; like is subjective taste.
Never mix them into one score. Record playback position and watched
fraction with the like, so a like at the start and a like after
watching to the end are distinguishable.

```json
{
  "type": "like",
  "video_id": "abc123",
  "position_ms": 372000,
  "watched_fraction": 0.61,
  "value": 1
}
```

Unpresented candidates are weak negatives only because a
`candidates_presented` event exists to anchor them. Without that
event, "not chosen" means nothing.

## Rule 3 — two learning layers, explicit signals as constraints

This is the answer to the TikTok / YouTube asymmetry Yosuke
described: TikTok learns too fast from implicit signals (a little
bite content yanks the whole feed), YouTube learns too slowly.
Both under-learn explicit operations.

- **Fast layer (session, decays in hours):** implicit signals only
  (dwell, completion). It may move the current session's
  recommendations quickly, and it forgets quickly.
- **Slow layer (long-term taste):** moves only on repetition, or
  immediately on an explicit signal. Explicit operations are
  constraints, not one feature among hundreds: an
  `auto_tag_removed` excludes that tag dimension, a `like`/`tag_selected`
  promotes it. An implicit signal never overrides an explicit
  constraint.
- **Visible effect:** after an explicit operation the user must be
  able to see it take effect (e.g. the removed tag stops appearing
  for that video / dimension). If pressing it changes nothing
  observable, the user learns the operation is useless and stops
  using it — the vicious circle described in the chat.

## Scope and open decisions (Yosuke's call)

1. First implementation target: YT Player only (local Room table for
   the event log), or a shared event-log module for YT Player +
   music recommendation + content-plus-map from the start?
2. Tag candidate generation for YT Player: what generates candidates
   for local downloaded videos — title/channel text only at first,
   or subtitles once a subtitle source exists? (Subtitles are also
   the open gap in `vertical-player-ui.md`.)
3. Like UI: does YT Player get a like button at all in v1, or does
   tagging come first and like later?
4. Retention: event log is append-only by design — is there any
   expiry, or does it grow indefinitely on-device?

## What is deliberately not in this draft

- No model, no reranker implementation, no recommendation algorithm.
  This is the data contract only; the learning side consumes it.
- No sync / server. YT Player data stays local until a sync decision
  is made.

## Addendum 2026-11-30: tags are born on the downloader side

Yosuke's direction (2026-11-30): tagging belongs at download time,
where the material is richest — not in the player. The downloader
(YT-DL Test) is being asked to bridge `description` / `source_tags`
/ `categories` from `extract_info` and to embed the tags it
generates at download time as `tags` in the meta.json freeform
atom. The player side changes when that schema lands; until then
the current behaviour (tagger-v0.1-rules) stands.

Player-side contract once embedded `tags` exist:

- The reader picks `tags` up from meta.json at scan time, like
  title/channel today, and the index stores them per video.
- A video WITH embedded tags treats them as authoritative for
  display and library filtering. The rule tagger generates no
  candidates for such a video and never auto-applies.
- A video WITHOUT embedded tags (older downloads) keeps the
  current behaviour unchanged: rule candidates, auto-apply at
  the threshold, the tag sheet as today.
- The event log stays the player's responsibility either way.
  Embedded tags are the *initial* tags: a user removing one
  records the existing `auto_tag_removed` event (a hard negative
  — the tag never returns for that video even though it stays
  in the file), and manual additions keep recording
  `tag_selected`. Derived state = embedded − removed + manual.
- Display class for embedded tags: machine-generated, so they
  render in the outlined "auto" style; the recorded model label
  is the downloader's, not tagger-v0.1-rules.
