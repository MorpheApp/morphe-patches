# ASS/SSA community captions

This integration uses the Java API and native libraries from
[MorpheApp/libass-jni](https://github.com/MorpheApp/libass-jni). It adds no native
source code to this repository. Plain NekoCap tracks keep the existing renderer.
ASS/SSA uses the same playback session, media clock and video viewport, with
publisher styling handled by libass rather than Appearance overrides.

## Dependency and distribution

The build pins the official **v0.1.0** native archive and SHA256SUMS.
`prepareLibass` downloads and verifies them, checks the release metadata and
native payload checksums, and stages the Java API, four-ABI libraries and license
assets. It does not download, rebuild or vendor native sources. Python 3 is
required for this build step. An existing download cache can be supplied with
`-PlibassReleaseCache=/path/to/cache`; the same pinned checks apply.

The MPP carries the native libraries and notices. The corresponding source and
its checksum are published with the
[libass-jni v0.1.0 release](https://github.com/MorpheApp/libass-jni/releases/tag/v0.1.0),
not with Morphe patches releases. Preserve equivalent access to these sources,
GPLv3 and third-party notices, and FriBidi's LGPL source/relinking rights.
No runtime hash check restricts modified replacement libraries.

Run staging safeguards with `python3 -m unittest discover -s tools -p test_prepare_libass.py`.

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
