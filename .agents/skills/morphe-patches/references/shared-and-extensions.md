# Shared Layers, Java Extensions, Resources & Strings

Cross-app conventions for `shared`, `shared-youtube`, `all`, Java extension code, UI dialogs/sheets, and string localization in `MorpheApp/morphe-patches`.

---

## 1. Shared vs. App-Specific Placement

| Layer | Patch Kotlin Path | Extension Java Path | When to Use |
| :--- | :--- | :--- | :--- |
| **Shared (YouTube + Music / Cross-App)** | `patches/src/main/kotlin/app/morphe/patches/shared/` | `extensions/shared/library/src/main/java/app/morphe/extension/shared/` (all core apps) or `extensions/shared-youtube/library/src/main/java/app/morphe/extension/shared/` (YouTube + Music) | Reusable base patches (`BaseThemePatch`, `SettingsPatch`, `FixProtoLibraryPatch`), Litho/proto hooks, core UI/theme primitives |
| **All-App Utilities** | `patches/src/main/kotlin/app/morphe/patches/all/` | `extensions/all/change-version-code/src/main/java` (feature-specific) | Manifest/package/resource infrastructure (`AddResourcesPatch`, `CloneAppPatch`, `SpoofSignaturePatch`) |
| **Single Core App** | `patches/src/main/kotlin/app/morphe/patches/{youtube,music,reddit}/` | `extensions/{youtube,music,reddit}/src/main/java/app/morphe/extension/{youtube,music,reddit}/` | App-specific fingerprints, feature hooks, or UI |

- Do not force cross-app sharing when it introduces brittle special-case workarounds; parallel app-specific implementations are acceptable when behavior differs fundamentally.

---

## 2. Java Extension Standards

- **Zero-cost when disabled**: Check the patch's `BooleanSetting` / `EnumSetting` first in hot hooks and return immediately. Do not spawn threads, allocate UI views, register receivers, or touch network/storage when disabled.
- **Exception safety**:
  - Wrap non-trivial `@SuppressWarnings("unused")` injection entry points in:
    ```java
    try {
        ...
    } catch (Exception ex) {
        Logger.printException(() -> "methodName failure", ex);
    }
    ```
  - Simple single-expression getters returning a setting boolean do not need `try/catch`.
  - Never swallow exceptions silently.
- **Annotations & Style**:
  - Use `@Nullable` for nullable parameters, fields, and return values.
  - Omit `@NonNull` except when overriding/implementing methods that already have it.
  - Prefer `final` on local primitive variables and immutable fields; do not use `final` on local object variables or local array declarations.
  - Keep comments plain ASCII unless quoting Unicode literals. Replace magic numbers with named constants.
  - Avoid `AndroidManifest.xml` additions (`Activity`, `<uses-permission>`, etc.); root-mounted installs run against the stock manifest, so show custom UI in dialogs/sheets over the active `Activity`.

### Shared UI Primitives (`extensions/shared/library`)
- Modal dialogs: `CustomDialog.Builder` (`app.morphe.extension.shared.ui.CustomDialog`). Supports `setTitle`, `setMessage` (`CharSequence` / `Spanned`), `setEditText`, `addContent`, `setOkButton`, `setCancelButton`, `setNeutralButton`.
- Bottom sheets: `SheetBottomDialog` (`createMainLayout(context, null)`, `createTitle`, `createCappedScrollView`, `createSliderRow`, `createSlideDialog`).
- Theme colors & dimensions: `ThemeUtils` (`getDialogBackgroundColor()`, `getAppForegroundColor()`, `getAppBackgroundColor()`) and `Dim` (`Dim.dp(...)`, `Dim.dp16`, etc.).

---

## 3. Bundled Resources & String Localization (`CheckStringResources`)

### Resource Copying
- Use `copyResources("<bundle-folder>", ResourceGroup("drawable", ...), ...)` from `app.morphe.util` for drawables, layouts, and XML assets stored under `patches/src/main/resources/<bundle-folder>/`.
- Settings patches wire `addResourcesPatch` + `addAppResources("shared" | "shared-youtube" | "youtube" | "music" | "reddit")` so runtime strings resolve cleanly.

### String Rules (Strict)
Edit **only** English `values/` files:
- `patches/src/main/resources/addresources/values/shared/strings.xml`
- `patches/src/main/resources/addresources/values/shared-youtube/strings.xml`
- `patches/src/main/resources/addresources/values/youtube/strings.xml`
- `patches/src/main/resources/addresources/values/music/strings.xml`
- `patches/src/main/resources/addresources/values/reddit/strings.xml`
- `patches/src/main/resources/addresources/values/sponsorblock/strings.xml`

Enforced by `:patches:checkStringResources` (backed by `TranslationsJson` / Crowdin sync):
1. **Never edit `values-*` locale folders** directly (Crowdin overwrites them).
2. **One argument**: Always use `%s` (never `%1$s`, `%d`, or `%f`).
3. **Two or more arguments**: Always use indexed `%1$s`, `%2$s`, ... so translators can reorder clauses safely.
4. **Numeric format specifiers**: Avoid `%d`/`%f` unless decimal precision or padding is required (e.g., `%.1f`).
5. **Preference keys**: Match `SwitchPreference`/`ListPreference` key conventions (`<key>_title`, `<key>_summary`, `<key>_entry_*`).
