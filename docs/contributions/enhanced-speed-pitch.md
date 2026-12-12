# Enhanced playback speed and pitch

This contribution extends the existing Playback speed patch. A single native-style
player sheet provides independent speed and pitch factors from 0.25 to 3.00,
0.01 steps, a link switch and instant Apply. The player menu entry follows the
native Download/Downloaded row. Existing percent settings migrate once. A factor
of 1.00 returns the corresponding parameter to the native player.

## Implementation

The existing ExoPlayer interface supplies playback parameters. Per-player state
is weakly held so native podcasts, temporary players, A/V transfer and Crossfade
retain their own parameters. Crossfade converts media-time distances to elapsed
time using the actual applied speed. Disabled hooks return before player-map
locking, menu parsing, listener registration or scheduled work.

Fingerprints use menu structure, resource names and framework calls. The shared
menu fingerprint is cleared after other patches may clone its parameters. The
rendered-list hook preserves the existing list register and native renderer.
English strings are changed only in values/; Crowdin translations are untouched.

## Review boundary

Base: official Morphe v2.6.0-dev.10, 59b65a078. This branch has no dependency on
Manual Song Replacement and does not include its mappings, queue transactions or
UI. The adjacent shared menu schema/helper and ExoPlayer parameter-hook changes
are required by this feature. Official compatibility metadata is unchanged. The combined validation bundle
alone adds 9.49.51 as an explicit device-test target. No issues or PRs have been submitted.

Validation results and device/static distinctions are in the compatibility report
delivered with the contribution bundle. The device-tested recovery point is
5a013edd2; changes in this contribution require fresh device testing.

## Validation results

2,700 standalone Music JVM tests pass. The final two targeted native APK
tests pass. All five official targets (9.15.51, 9.35.54, 9.44.56, 9.47.53,
9.49.53) pass --validate, APK rebuild/signing and scoped register/access analysis.
The extra 9.49.51 standalone diagnostic uses force because upstream metadata does
not advertise it; the combined test bundle includes it explicitly without force.

The full combined regression run passes 3,730 JVM tests and 85 of 94 patch cases
with 9 expected platform/APK skips. Six final native APK tests cover standalone
and combined hooks. The combined 9.49.51 APK applies 69 patches and passes SDK
checks for 11 DEX plus APK/signature and the menu register regression. These
results are JVM/build/static checks, not Android runtime compatibility claims.
See the accompanying compatibility report for patch profiles and limitations.

The diff independently applies cleanly to current upstream dev c8a03a5bf. Builds
remain pinned to dev.10/Patcher 2.8.2; the Patcher 2.9 migration has not been built
or runtime-tested here. No upstream issue or PR has been submitted.

The rendered player menu is required only from 9.35 onward; 9.15 uses the legacy path.
