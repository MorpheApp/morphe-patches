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
