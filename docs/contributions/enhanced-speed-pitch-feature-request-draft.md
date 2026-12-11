# Draft feature request: Enhanced Playback Speed & Pitch

Status: draft for Liso's review; not submitted.

## Request

This extends the existing Playback speed patch with independent pitch, fine steps and a consistent native-style player sheet.

## Existing discussion

Existing discussion: https://github.com/MorpheApp/morphe-patches/issues/3064 (Pitch Controls). Reuse or link this discussion instead of filing a duplicate.

## Scope

Use native renderers, queue commands and existing playback-transfer infrastructure.
Do not edit server playlists, add polling, add a database or fetch metadata for UI
that is already stored locally. Keep disabled hooks cheap. Preserve other patches.

## Proposed review

No dependency on Manual Song Replacement. Required shared changes: ExoPlayer parameter bridge and native menu schema/helper.

Please review the accompanying implementation notes, standalone diff and
compatibility report before scheduling any upstream submission. Static/JVM
results are not Android runtime compatibility claims.
