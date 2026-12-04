# ASS/SSA community captions

This integration uses the Java API and native libraries from
[MorpheApp/libass-jni](https://github.com/MorpheApp/libass-jni). It adds no native
source code to this repository. Plain NekoCap tracks keep the existing renderer.
ASS/SSA uses the same playback session, media clock and video viewport, with
publisher styling handled by libass rather than Appearance overrides.

## Dependency and distribution

The build uses the `app.morphe:libass-jni` AAR from GitHub Packages, like the
other Morphe dependencies; its version is set in `gradle/libs.versions.toml`. The
YouTube extension compiles against its Java API. The patches module unpacks the
four-ABI native libraries and license notices from the same AAR into the MPP. No
native code is built or vendored here.

The corresponding source and its checksum are published with the matching
[libass-jni release](https://github.com/MorpheApp/libass-jni/releases), not with
Morphe patches releases. Preserve equivalent access to these sources, GPLv3 and
third-party notices, and FriBidi's LGPL source/relinking rights.
No runtime hash check restricts modified replacement libraries.

## Fallback and acceptance

Stock-package/mount installs omit native payloads. Missing native libraries reject
ASS selection without changing ordinary captions or plain community playback.
Native loading, input limits and synchronized session destruction remain in the
external library. The integration rejects stale loads and retains bounded raw
file download/decompression and viewport-sized frame buffers.

Earlier local code was tested on a physical device; that is not runtime acceptance
of this branch. Before runtime acceptance, test ASS video `i8XnOZgtE34`, plain video
`c-U85Aa-F_c`, seek, video changes, player transitions, Off, missing libraries and
root-install fallback. Fonts, complex visual fidelity and sustained memory/CPU
behavior still require device review. NekoCap service/content permissions remain
a separate distribution consideration.
