# Draft feature request: Manual Song Replacement with persistent Audio/Video switching

Status: draft for Liso's review; not submitted.

## Request

Let users choose a local replacement for an individual playlist track, preserve the original playlist position and switch between the original Video and chosen Official Audio.

## Existing discussion

A public issue-title/body search for "song replacement" returned no matching issue at preparation time. Maintainer review is still required before deciding whether to open a request.

## Scope

Use native renderers, queue commands and existing playback-transfer infrastructure.
Do not edit server playlists, add polling, add a database or fetch metadata for UI
that is already stored locally. Keep disabled hooks cheap. Preserve other patches.

## Proposed review

No dependency on Enhanced Playback Speed & Pitch. Requires existing Audio/Video Switch, playlist tap commands, protobuf registry/parser and settings patches.

Please review the accompanying implementation notes, standalone diff and
compatibility report before scheduling any upstream submission. Static/JVM
results are not Android runtime compatibility claims.
