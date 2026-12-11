# Manual song replacement with persistent Audio/Video switching

This optional patch adds one Replace song/Edit song replacement item immediately
below Add to queue, only for individual tracks on their own native playlist page.
A YouTube/YouTube Music link or direct ID is validated before a device-local A-to-B
mapping and target renderer are saved. Saving does not start playback or edit the
server playlist. The original song can be restored from the same dialog.

## Implementation

Native playlist and queue batches reuse saved target metadata without a search
or repeated metadata request. Native payload preparation changes the actual B
renderer and playback command together before queue materialization. UID/order
and native queue persistence remain native-owned. A bounded private protobuf
marker retains exact A/playlist/occurrence and temporary Video selection across
serialization, including different A tracks targeting the same B. Reverse-ID
guessing and chained A-to-B-to-C replacement are excluded.

Known Video A/Official Audio B pairs reuse native queue commands and playback
transfer in both directions without lookup/picker. Temporary Video does not edit
the saved mapping or allow automatic switching to force B. Existing late-insertion
receipts, duplicate prevention, seek/pause transfer, Crossfade restrictions and
the backing-store snapshot lock-order protection are retained.

Unmarked legacy B payloads cannot safely reveal a lost source occurrence; fresh
native playlist context is required. Disabling restores previously modified
rows/payloads, so those cleanup paths remain active. Untouched disabled shelf and
display hooks return before serialization/state allocation. Diagnostic menu logs
are debug-only and no forced stack trace is captured.

## Review boundary

Base: official Morphe v2.6.0-dev.10, 59b65a078. No dependency on Enhanced Speed &
Pitch. Dependencies are existing Audio/Video Switch, native playlist tap actions,
protobuf parser/registry and settings infrastructure. Shared queue snapshot
changes for Jam/AV prevent the prior observable-lane/backing-store lock inversion.
Auto Song Version changes only coordinate manual ownership and the shared queue
transaction lock; unmapped tracks retain the existing flow.

No personal translation overrides, unrelated features or upstream submissions
are included. English source strings are in values/ only. The accompanying
compatibility report distinguishes JVM/static validation from Android runtime.
The device-tested recovery point is 5a013edd2; this revised branch needs device
validation, especially process death, rapid Next, reorder/shuffle and A/V transfer.

## Validation results

2,776 standalone Music JVM tests pass. The final two targeted native APK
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

Direct native row-menu opening is required from 9.44 onward; older targets use
CommandResolver. The BrowseFragment identity disambiguates the page-model hook.
