# Fingerprints, Smali Manipulation & Testing

Concrete `app.morphe.patcher` API patterns and local/CI verification workflows for `MorpheApp/morphe-patches`.

---

## 1. Fingerprint DSL Rules & Examples

Store fingerprints in sibling `Fingerprints.kt` files (`internal object ...Fingerprint : Fingerprint(...)`) or shared fingerprint files. In new or modified code, use built-in `InstructionFilter`s and avoid `custom = { }`, manual instruction-index loops, and `anyInstruction`.

```kotlin
internal object AudioFocusRequestFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        string("AudioFocus Requested"),
        methodCall(
            opcode = Opcode.INVOKE_DIRECT,
            name = "<init>",
            parameters = listOf(
                $$"Landroid/media/AudioManager$OnAudioFocusChangeListener;",
                "Landroid/os/Handler;",
                "Landroidx/media/AudioAttributesCompat;",
                "Z"
            )
        )
    )
)
```

Matching Android resource IDs reliably without hardcoded hex constants:

```kotlin
internal object AdOverlayInflateFingerprint : Fingerprint(
    filters = listOf(
        resourceLiteral(ResourceType.LAYOUT, "default_ad_overlay"),
        methodCall(name = "inflate"),
        resourceLiteral(ResourceType.ID, "skip_ad_button"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "findViewById",
            returnType = "Landroid/view/View;"
        )
    )
)
```

### Key Matching Rules
- **Single-match precision**: Except with `matchAll()`, a fingerprint must match one unique method (`--validate` enforces this). Never hide broken matches with `matchOrNull()`.
- **`InstructionLocation`**: Omit location filters when already unique. Use `MatchAfterImmediately()` only for spec-adjacent instructions (`invoke` -> `move-result`); otherwise use `MatchAfterWithin(n)` / `MatchBeforeWithin(n)` with +1 to +5 slack.
- **Shared fingerprints**: If an earlier patch mutates the target method of a shared fingerprint, call `SharedFingerprint.clearMatch()` before reading `instructionMatches`.
- **Version splits**: When old and new app versions differ structurally, keep separate legacy vs. modern fingerprints and branch on `VersionCheckPatch` properties (`is_21_23_or_greater`, `is_2026_24_0_or_greater`, etc.):

```kotlin
val backgroundPlaybackAllowedMatch = if (is_21_23_or_greater) {
    BackgroundPlaybackSettingsFingerprint.instructionMatches.first()
} else {
    BackgroundPlaybackSettingsLegacyFingerprint.instructionMatches[1]
}
backgroundPlaybackAllowedMatch.getMethodCalled().addIsPatchEnabledHook()
```

---

## 2. Smali Hooks & `addPatchInterface`

- Resolve called methods and accessed fields from `instructionMatches`:
  - `instructionMatches[i].getMethodCalled()`
  - `instructionMatches[i].fieldReference`
- Use patcher helpers (`p0Register`, `registersUsed[N]`) and scratch registers (`t0`, `t1`, ...) instead of `FreeRegisterProvider` / `findFreeRegister()` in new/modified hooks.
- Use inline `:label` + `nop` at the end of inserted smali blocks; use `ExternalLabel` only to jump to an existing instruction elsewhere in the method.
- Use `addInstructionsAtControlFlowLabel(index, ...)` when inserting at an instruction targeted by branches.
- Use `method.returnEarly(...)` for constant returns.

### Bridging Obfuscated Classes Without Reflection

Use `addPatchInterface()` (instead of Java reflection) in any of three supported forms:

1. **Smali body**:
   ```kotlin
   PlaybackParametersSetterFingerprint.classDef.apply {
       addPatchInterface(
           EXTENSION_EXOPLAYER_INTERFACE,
           "patch_setPlaybackParameters",
           """
               new-instance v0, $playbackParametersType
               invoke-direct { v0, p1, p2 }, $playbackParametersConstructorReference
               invoke-virtual { p0, v0 }, $setPlaybackParametersReference
               return-void
           """
       )
   }
   ```
2. **Forward directly to an obfuscated `Method`**:
   ```kotlin
   classDef.addPatchInterface(EXTENSION_STATE_INTERFACE, "patch_isOnTheGoActive", stateGetter)
   ```
3. **Generate getter directly from a `FieldReference`**:
   ```kotlin
   classDef.addPatchInterface(FLAIR_INTERFACE, "patch_getText", it.instructionMatches[0].fieldReference)
   ```
   (Or append `classDef.interfaces.add(INTERFACE)` directly if the obfuscated class already declares matching public Java methods.)

---

## 3. Gradle Verification & Conditional Morphe CLI Validation

### Gradle Suite (Matches `.github/workflows/build_pull_request.yml`)

```bash
# 1. Verify all English & locale string placeholders
./gradlew :patches:checkStringResources --no-daemon

# 2. Run patch & extension unit tests
./gradlew :patches:test :extensions:youtube:testDebugUnitTest :extensions:music:testDebugUnitTest --no-daemon

# 3. Build signed patches bundle (.mpp in patches/build/libs/)
./gradlew :patches:buildAndroid -PpatchesName="Morphe Test Build" --no-daemon
```

> `:patches:buildAndroid` modifies the jar in place with `classes.dex`; run unit tests before packaging. If a pre-existing upstream dependency blocks an unrelated extension subproject on your local JDK, state exact tested vs. blocked scope when reporting results.

### Morphe CLI Validation (When CLI JAR & Target APKs Are Available Locally)

If both Morphe CLI and the required target APKs exist locally:

```bash
# Validate fingerprint precision against latest non-experimental and latest experimental APKs
java -jar <path/to/morphe-cli.jar> patch \
  --validate \
  -p patches/build/libs/patches-<version>.mpp \
  -o <out.apk> <target.apk>

# Bypass version check (-f) when verifying a minimum supported APK boundary
java -jar <path/to/morphe-cli.jar> patch \
  -f \
  -p patches/build/libs/patches-<version>.mpp \
  -o <out-min.apk> <older-target.apk>
```

- Every non-`matchAll()` fingerprint must pass `--validate` with zero errors and single-method precision.
- If Morphe CLI or target APKs are not available locally, complete the Gradle verification commands and explicitly report that CLI APK validation was not run.
