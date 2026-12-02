# Third-party components

The JNI bridge is covered by the repository LICENSE and NOTICE. Third-party sources, native binaries, fonts and community subtitles are not vendored here. The build downloads pinned source archives; `sources.sha256` records their hashes. License texts in `licenses/` are unmodified copies from those exact inputs.

| Component | Version | License | Upstream |
|---|---|---|---|
| libass | 0.17.5 | ISC | https://github.com/libass/libass/tree/0.17.5 |
| FreeType | 2.14.1 | FreeType License | https://freetype.org/ |
| HarfBuzz | 11.5.1 | Old MIT; preserve applicable per-file notices | https://github.com/harfbuzz/harfbuzz/tree/11.5.1 |
| FriBidi | 1.0.16 | LGPL-2.1; preserve applicable source notices | https://github.com/fribidi/fribidi/tree/v1.0.16 |
| Playfair Display | pinned Google Fonts revision | SIL OFL-1.1 | https://github.com/google/fonts/tree/f4f3b47f2c7e88edeb26d0127d314f75be2b1bb3/ofl/playfairdisplay |

`stage.sh` copies the library/font licenses and the installed NDK NOTICE into the optional resource bundle. Keep the corresponding source, build inputs, modifications and applicable notices with any later binary distribution. FriBidi remains a separate shared library; actual library replacement/relinking and the obligations for distributing a combined Android application still require release review. An APK signature or successful compilation does not establish those rights or compliance.

The bundled Playfair Display font is unmodified. Keep its copyright, Reserved Font Name and OFL text. Other fonts obtained from caption tracks are not covered by that font license and require their own permissions before redistribution.

NekoCap client/server source licenses do not grant rights to the hosted service or its caption catalog. No client/server code or community caption/font payload is copied into this repository. Service authorization and content-distribution permissions remain unresolved. These source-review Drafts are not a binary release or a claim that those permissions have been obtained.
