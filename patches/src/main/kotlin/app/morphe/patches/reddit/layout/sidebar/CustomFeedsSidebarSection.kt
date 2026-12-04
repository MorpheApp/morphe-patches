/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidebar

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

internal const val STRING_TYPE = "Ljava/lang/String;"
private const val COMMUNITY_ICON_TYPE = "Lcom/reddit/presentation/subreddit/view/CommunityIcon;"
private const val SUBREDDIT_ICON_URL_TYPE =
    $$"Lcom/reddit/presentation/subreddit/view/SubredditIcon$Url;"
private const val SUBREDDIT_ICON_DEFAULT_TYPE =
    $$"Lcom/reddit/presentation/subreddit/view/SubredditIcon$Default;"
private const val PROFILE_VERIFICATION_STATUS_TYPE =
    "Lcom/reddit/useridentity/ProfileVerificationStatus;"

private val COMMUNITY_ROW_PREFIX = listOf(
    "J",
    COMMUNITY_ICON_TYPE,
    STRING_TYPE,
    STRING_TYPE,
    STRING_TYPE,
    STRING_TYPE,
    "Ljava/lang/Boolean;",
    "Z",
)

internal fun makeHeaderItemConstructorPublic() {
    val headerItemClass = mutableClassDefBy(HEADER_ITEM_CLASS)
    val ctor = headerItemClass.methods.firstOrNull { method ->
        method.name == "<init>" &&
            method.returnType == "V" &&
            method.parameterTypes.map { it.toString() } == listOf(STRING_TYPE, "I", STRING_TYPE, "I")
    }.orPatchException("Could not find HeaderItem constructor in $HEADER_ITEM_CLASS")
    ctor.accessFlags = (ctor.accessFlags and AccessFlags.PRIVATE.value.inv()) or AccessFlags.PUBLIC.value
}

internal fun verifyIconAndVerificationClasses() {
    val urlClass = classDefByOrNull(SUBREDDIT_ICON_URL_TYPE)
        .orPatchException("Could not find $SUBREDDIT_ICON_URL_TYPE")
    urlClass.methods.firstOrNull {
        it.name == "<init>" &&
            it.parameterTypes.map { p -> p.toString() } == listOf("Ljava/lang/Integer;", STRING_TYPE)
    }.orPatchException("Missing expected constructor in $SUBREDDIT_ICON_URL_TYPE")

    val defaultClass = classDefByOrNull(SUBREDDIT_ICON_DEFAULT_TYPE)
        .orPatchException("Could not find $SUBREDDIT_ICON_DEFAULT_TYPE")
    defaultClass.methods.firstOrNull {
        it.name == "<init>" &&
            it.parameterTypes.map { p -> p.toString() } == listOf("Z", "Ljava/lang/Integer;")
    }.orPatchException("Missing expected constructor in $SUBREDDIT_ICON_DEFAULT_TYPE")

    val statusClass = classDefByOrNull(PROFILE_VERIFICATION_STATUS_TYPE)
        .orPatchException("Could not find $PROFILE_VERIFICATION_STATUS_TYPE")
    statusClass.staticFields.firstOrNull {
        it.name == "NOT_VERIFIED" && it.type == PROFILE_VERIFICATION_STATUS_TYPE
    }.orPatchException("Missing NOT_VERIFIED field in $PROFILE_VERIFICATION_STATUS_TYPE")
}

internal fun resolveHeaderModelType(): String {
    val headerClass = HeaderItemUiModelToStringFingerprint.originalClassDef
    val headerModelType = headerClass.type
    val expectedParams = listOf("J", HEADER_ITEM_CLASS, "Z", STRING_TYPE, "Z")
    headerClass.methods.firstOrNull { method ->
        method.name == "<init>" &&
            method.returnType == "V" &&
            (method.accessFlags and AccessFlags.PUBLIC.value) != 0 &&
            method.parameterTypes.map { it.toString() } == expectedParams
    }.orPatchException("Section header model $headerModelType missing expected constructor")
    return headerModelType
}

internal fun resolveDividerSpec(favoritesCall: Method): Pair<String, MethodReference> {
    val instructions = favoritesCall.implementation?.instructions?.toList().orEmpty()
    val newInstanceIdx = instructions.indexOfFirst { it.opcode == Opcode.NEW_INSTANCE }
        .takeIf { it != -1 }
        .orPatchException("Could not find divider NEW_INSTANCE in $favoritesCall")
    val dividerType = instructions[newInstanceIdx].getReference<TypeReference>()?.type
        .orPatchException("Divider NEW_INSTANCE missing TypeReference in $favoritesCall")

    val ctorRef = instructions.drop(newInstanceIdx + 1).firstNotNullOfOrNull { instr ->
        if (instr.opcode == Opcode.INVOKE_DIRECT) {
            instr.getReference<MethodReference>()
                ?.takeIf { it.name == "<init>" && it.parameterTypes.isEmpty() }
        } else {
            null
        }
    }.orPatchException("Could not find divider no-arg <init> after NEW_INSTANCE in $favoritesCall")

    return dividerType to ctorRef
}

internal fun resolveRowModelConstructor(): Method {
    val rowClass = SubredditItemUiModelToStringFingerprint.originalClassDef
    return rowClass.methods.filter { method ->
        if (method.name != "<init>" || method.returnType != "V") return@filter false
        if ((method.accessFlags and AccessFlags.PUBLIC.value) == 0) return@filter false
        val params = method.parameterTypes.map { it.toString() }
        params.size in 12..13 &&
            params.take(8) == COMMUNITY_ROW_PREFIX &&
            params[9] == PROFILE_VERIFICATION_STATUS_TYPE &&
            params[10] == STRING_TYPE &&
            params[11] == "Z" &&
            (params.size == 12 || params[12] == "I")
    }.minByOrNull { it.parameterTypes.size }
        .orPatchException("Expected 1 community row model constructor, found 0")
}

internal fun buildNewFeedRowSmali(rowCtor: Method): String {
    val lines = mutableListOf(
        "move-object/from16 v0, p4",
        "if-eqz v0, :default_icon",
        "invoke-virtual { v0 }, Ljava/lang/String;->isEmpty()Z",
        "move-result v1",
        "if-nez v1, :default_icon",
        "new-instance v3, $SUBREDDIT_ICON_URL_TYPE",
        "const/4 v1, 0x0",
        "invoke-direct { v3, v1, v0 }, $SUBREDDIT_ICON_URL_TYPE-><init>(Ljava/lang/Integer;Ljava/lang/String;)V",
        "goto :icon_ready",
        ":default_icon",
        "new-instance v3, $SUBREDDIT_ICON_DEFAULT_TYPE",
        "const/4 v1, 0x0",
        "const/4 v2, 0x0",
        "invoke-direct { v3, v1, v2 }, $SUBREDDIT_ICON_DEFAULT_TYPE-><init>(ZLjava/lang/Integer;)V",
        ":icon_ready",
        "check-cast v3, $COMMUNITY_ICON_TYPE",
        "new-instance v0, ${rowCtor.definingClass}",
    )
    var reg = 1
    rowCtor.parameterTypes.forEachIndexed { idx, paramType ->
        val type = paramType.toString()
        when (idx) {
            0 -> lines.add("move-wide/from16 v$reg, p0")

            1 -> {
                // v3 already holds the CommunityIcon created above.
            }

            2, 3, 10 -> lines.add("move-object/from16 v$reg, p2")

            4, 5 -> lines.add("move-object/from16 v$reg, p3")

            9 -> lines.add(
                "sget-object v$reg, $PROFILE_VERIFICATION_STATUS_TYPE->NOT_VERIFIED:$PROFILE_VERIFICATION_STATUS_TYPE"
            )

            else -> if (type == STRING_TYPE) {
                lines.add("const-string v$reg, \"\"")
            } else {
                lines.add(if (reg <= 15) "const/4 v$reg, 0x0" else "const/16 v$reg, 0x0")
            }
        }
        reg += if (type == "J" || type == "D") 2 else 1
    }
    lines.add("invoke-direct/range { v0 .. v${reg - 1} }, $rowCtor")
    lines.add("return-object v0")
    return lines.joinToString("\n")
}

internal fun MutableClass.replaceExtensionMethod(
    methodName: String,
    smali: String,
) {
    val placeholder = methods.single { it.name == methodName }
    methods.remove(placeholder)

    addMethod(
        name = placeholder.name,
        accessFlags = AccessFlags.getAccessFlagsForMethod(placeholder.accessFlags).toList(),
        returnType = placeholder.returnType,
        parameters = placeholder.parameterTypes.map { it.toString() },
        smali = smali
    )
}

internal fun Instruction.invokeRefOrNull(op: Opcode, rangeOp: Opcode): MethodReference? {
    if (opcode != op && opcode != rangeOp) return null
    return getReference<MethodReference>()
}

internal fun sameSignature(a: MethodReference, b: MethodReference): Boolean =
    a.definingClass == b.definingClass &&
        a.name == b.name &&
        a.returnType == b.returnType &&
        a.parameterTypes.map { it.toString() } == b.parameterTypes.map { it.toString() }

internal fun <T : Any> T?.orPatchException(message: String): T = this ?: throw PatchException(message)
