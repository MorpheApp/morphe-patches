/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4570
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.interaction.onthego

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Name of the "Skip to next" media session action, which is only shown while On-the-go is active.
 * Matches the getter of the action name.
 */
internal object OnTheGoSkipToNextActionFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    strings = listOf("com.google.android.youtube.SKIP_TO_NEXT")
)

/**
 * Constructor of the superclass of the media session actions. The first parameter is the On-the-go state.
 * 21.47+ removes the constructor of the action, which only calls this one.
 */
internal object OnTheGoSkipToNextActionConstructorFingerprint : Fingerprint(
    definingClass = { OnTheGoSkipToNextActionFingerprint.originalClassDef.superclass!! },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    name = "<init>"
)

/**
 * Seek length of the app, which is set from the double tap to seek length of the app settings.
 * The second parameter is the seek length, if it is set from elsewhere.
 */
internal object SeekLengthConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    parameters = listOf("L", "Lj$/util/Optional;"),
    filters = listOf(
        literal(10),
        methodCall(name = "ofSeconds", location = MatchAfterWithin(1)),
        methodCall(
            smali = "Lj$/util/Optional;->orElse(Ljava/lang/Object;)Ljava/lang/Object;",
            location = MatchAfterWithin(2)
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(3)
        )
    )
)

internal object OnTheGoStateConstructorFingerprint : Fingerprint(
    definingClass = { OnTheGoSkipToNextActionConstructorFingerprint.originalMethod.parameterTypes.first() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    name = "<init>",
    filters = listOf(
        methodCall(smali = "Ljava/lang/Object;-><init>()V"),
        newInstance("Ljava/util/concurrent/atomic/AtomicBoolean;")
    )
)

/**
 * Returns if On-the-go is active.
 * 21.48 and older.
 */
internal object OnTheGoStateGetterLegacyFingerprint : Fingerprint(
    definingClass = { OnTheGoSkipToNextActionConstructorFingerprint.originalMethod.parameterTypes.first() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        // Older versions keep the state in a field of type Object, as the class is shared with other code.
        methodCall(smali = "Ljava/util/concurrent/atomic/AtomicBoolean;->get()Z")
    )
)

/**
 * Returns if On-the-go is active.
 * 21.49+ can also keep the state in an object, with the active field of [OnTheGoStateSetterFingerprint].
 * Another method returns if it's active and not in another state of that object.
 */
internal object OnTheGoStateGetterFingerprint : Fingerprint(
    definingClass = { OnTheGoSkipToNextActionConstructorFingerprint.originalMethod.parameterTypes.first() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Ljava/util/concurrent/atomic/AtomicBoolean;->get()Z"),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, location = MatchAfterWithin(5))
    )
)

/**
 * Sets if On-the-go is active.
 */
internal object OnTheGoStateSetterFingerprint : Fingerprint(
    definingClass = { OnTheGoSkipToNextActionConstructorFingerprint.originalMethod.parameterTypes.first() },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        methodCall(smali = "Ljava/util/concurrent/atomic/AtomicBoolean;->set(Z)V"),
        methodCall(
            smali = "Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;",
            location = MatchAfterWithin(4)
        )
    )
)
