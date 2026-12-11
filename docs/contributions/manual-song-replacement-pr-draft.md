# Draft PR: feat(YouTube Music): Manual Song Replacement with persistent Audio/Video switching

Status: review draft only. Do not submit before approval and feature discussion.
Base: Morphe v2.6.0-dev.10 (59b65a078).

## Problem and behavior

Let users choose a local replacement for an individual playlist track, preserve the original playlist position and switch between the original Video and chosen Official Audio.

## Dependencies and scope

No dependency on Enhanced Playback Speed & Pitch. Requires existing Audio/Video Switch, playlist tap commands, protobuf registry/parser and settings patches.

The contribution excludes unrelated fork modifications and Vietnamese translation
overrides. Only English values/ source resources are edited; Crowdin owns
translations. Detailed implementation notes are in manual-song-replacement.md.

## Validation

2,776 standalone Music JVM tests and two targeted native APK tests pass.
All five official targets pass --validate, APK rebuilding and scoped native
register checks. The combined 9.49.51 SDK run applies 69 patches and validates
11 DEX files plus APK/signature. See the compatibility report and logs for exact
patch counts, --validate results, skipped tests and SDK/DEX checks. No successful
zero-patch run counts as validation. The supplied recovery baseline 5a013edd2
was device-tested by the user; these revised contribution commits have not been
run on Android in this environment.

## Maintainer review

Confirm interaction with native menu ownership, queue behavior and Crossfade,
review version gates/fingerprints and test on a real device before merge.
