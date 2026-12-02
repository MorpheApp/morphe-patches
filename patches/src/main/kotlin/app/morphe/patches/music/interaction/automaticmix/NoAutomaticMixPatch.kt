/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5712
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.automaticmix

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC_NO_AUTOMATIC_MIX
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/NoAutomaticMixPatch;"

/**
 * Lane of the queue with the songs autoplay adds. Lane 0 holds the songs that were chosen.
 * The autoplay setting decides whether this lane plays.
 */
private const val AUTOPLAY_LANE = 1

@Suppress("unused")
val noAutomaticMixPatch = patch(
    name = "No automatic mix",
    description = "Adds an option to play a single song without filling the queue with a mix. " +
            "The mix becomes autoplay songs instead, so the autoplay setting decides whether it plays.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC_NO_AUTOMATIC_MIX)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_no_automatic_mix", summary = true)
        )

        val loadMethod = QueueLoadFingerprint.method
        val queueClass = QueueLoadFingerprint.classDef
        val callbackType = loadMethod.parameterTypes[2].toString()

        // region The watch reply.

        // The queue loads each watch reply with this method, which ends by calling the load method.
        // It takes the reply and the same callback.
        val replyMethod = queueClass.methods.singleOrNull {
            it.returnType == "V" &&
                    !AccessFlags.STATIC.isSet(it.accessFlags) &&
                    it.parameterTypes.size == 2 &&
                    it.parameterTypes[0].startsWith("L") &&
                    it.parameterTypes[0].toString() != loadMethod.parameterTypes[0].toString() &&
                    it.parameterTypes[1].toString() == callbackType
        } ?: throw PatchException("Could not find where the queue loads a watch reply")
        val replyType = replyMethod.parameterTypes[0].toString()

        replyMethod.addInstructions(
            0,
            "invoke-static { p1 }, $EXTENSION_CLASS->onQueueLoad(Ljava/lang/Object;)V"
        )

        // The reply is handed to the queue in an event, built from the playback start it answers.
        // That start tells whether a playlist was chosen, or only a song.
        val eventClasses = mutableListOf<String>()
        classDefForEach { classDef ->
            if (classDef.methods.any { it.isReplyEventConstructor(replyType) }) {
                eventClasses += classDef.type
            }
        }
        val eventClass = eventClasses.singleOrNull()
            ?: throw PatchException("Expected one watch reply event, found ${eventClasses.size}")

        mutableClassDefBy(eventClass).methods.first { it.isReplyEventConstructor(replyType) }.addInstructions(
            0,
            "invoke-static { p1, p2 }, $EXTENSION_CLASS->onWatchReply(Ljava/lang/Object;Ljava/lang/Object;)V"
        )

        // endregion

        // region The queue load.

        // The queue methods the load method uses on itself: the size of a lane, removing songs from a
        // lane and adding songs to a lane.
        val ownTypes = setOf(queueClass.type, queueClass.superclass)
        fun queueMethod(parameters: String, returnType: String) =
            loadMethod.implementation!!.instructions.firstNotNullOfOrNull { instruction ->
                if (instruction.opcode != Opcode.INVOKE_VIRTUAL) return@firstNotNullOfOrNull null
                ((instruction as ReferenceInstruction).reference as? MethodReference)?.takeIf {
                    it.definingClass in ownTypes &&
                            it.parameterTypes.joinToString("") == parameters &&
                            it.returnType == returnType
                }
            }?.let { "${it.definingClass}->${it.name}($parameters)$returnType" }
                ?: throw PatchException("Could not find the queue method ($parameters)$returnType")

        val laneSize = queueMethod("I", "I")
        val laneRemove = queueMethod("III", "V")
        val laneAdd = queueMethod("IILjava/util/Collection;", "V")

        val parameterRegisters = loadMethod.parameterTypes.size + 1
        if (loadMethod.implementation!!.registerCount - parameterRegisters < 4) {
            throw PatchException("The queue load method has too few registers")
        }

        // The flag that the autoplay lane holds a mix. It routes the mix's next pages to the autoplay
        // lane, and keeps the queue list from waiting for more songs. The method that loads a saved
        // queue sets it when it puts songs in the autoplay lane. It takes the two lanes as lists.
        val autoplayLaneFlag = queueClass.methods.firstNotNullOfOrNull { method ->
            if (method.returnType != "Z" ||
                method.parameterTypes.size < 2 ||
                method.parameterTypes[0].toString() != "Ljava/util/List;" ||
                method.parameterTypes[1].toString() != "Ljava/util/List;"
            ) return@firstNotNullOfOrNull null

            method.implementation?.instructions?.firstNotNullOfOrNull { instruction ->
                if (instruction.opcode != Opcode.IPUT_BOOLEAN) return@firstNotNullOfOrNull null
                ((instruction as ReferenceInstruction).reference as FieldReference)
                    .takeIf { it.definingClass == queueClass.type }
            }
        } ?: throw PatchException("Could not find the autoplay lane flag")

        // The observable flag that the queue is endless, which hides the autoplay lane in the queue
        // list. The reply method sets it from the reply's song list, with 'flag.set(Boolean.valueOf(..))'.
        val replyInstructions = replyMethod.implementation!!.instructions.toList()
        val valueOfIndex = replyInstructions.indexOfLast {
            it.opcode == Opcode.INVOKE_STATIC &&
                    ((it as ReferenceInstruction).reference as MethodReference).let { method ->
                        method.definingClass == "Ljava/lang/Boolean;" && method.name == "valueOf"
                    }
        }
        if (valueOfIndex < 0) throw PatchException("Could not find where the queue is marked endless")
        val endlessFlag = replyInstructions.subList(maxOf(0, valueOfIndex - 3), valueOfIndex).lastOrNull {
            it.opcode == Opcode.IGET_OBJECT &&
                    ((it as ReferenceInstruction).reference as FieldReference).definingClass == queueClass.type
        }?.let { (it as ReferenceInstruction).reference as FieldReference }
            ?: throw PatchException("Could not find the endless queue flag")
        val setEndless = replyInstructions.drop(valueOfIndex + 1).take(3).firstOrNull {
            it.opcode == Opcode.INVOKE_VIRTUAL &&
                    ((it as ReferenceInstruction).reference as MethodReference).let { method ->
                        method.definingClass == endlessFlag.type &&
                                method.parameterTypes.joinToString("") == "Ljava/lang/Object;" &&
                                method.returnType == "V"
                    }
        }?.let { (it as ReferenceInstruction).reference as MethodReference }
            ?: throw PatchException("Could not find how the queue is marked endless")

        // The extension takes the mix off the parsed songs, so only the chosen song is loaded.
        // The rest of the mix goes to the autoplay lane, before the queue checks whether it needs more.
        loadMethod.addInstructionsWithLabels(
            0,
            """
                invoke-static { p1, p2 }, $EXTENSION_CLASS->takeMix(Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/List;
                move-result-object v0
                if-eqz v0, :load
                const/4 v1, $AUTOPLAY_LANE
                const/4 v2, 0x0
                invoke-virtual { p0, v1 }, $laneSize
                move-result v3
                if-eqz v3, :add
                invoke-virtual { p0, v1, v2, v3 }, $laneRemove
                :add
                invoke-virtual { p0, v1, v2, v0 }, $laneAdd
            """,
            ExternalLabel("load", loadMethod.getInstruction(0))
        )

        // Loading resets the autoplay lane flag, so set it at the end, like the app does when it adds
        // autoplay songs. The queue is not endless anymore: it is the chosen song and autoplay.
        val returnIndex = loadMethod.implementation!!.instructions.lastIndex
        val returnInstruction = loadMethod.getInstruction(returnIndex)
        if (returnInstruction.opcode != Opcode.RETURN_VOID) {
            throw PatchException("The queue load method does not end with a return")
        }
        val jumpsToReturn = loadMethod.implementation!!.instructions.any {
            (it as? BuilderOffsetInstruction)?.target?.location?.index == returnIndex
        }
        if (jumpsToReturn) throw PatchException("The queue load method returns early")

        loadMethod.addInstructionsWithLabels(
            returnIndex,
            """
                invoke-static { }, $EXTENSION_CLASS->wasMixMoved()Z
                move-result v0
                if-eqz v0, :done
                const/4 v0, 0x1
                iput-boolean v0, p0, $autoplayLaneFlag
                iget-object v0, p0, $endlessFlag
                sget-object v1, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;
                invoke-virtual { v0, v1 }, $setEndless
            """,
            ExternalLabel("done", returnInstruction)
        )

        // endregion
    }
}

private fun com.android.tools.smali.dexlib2.iface.Method.isReplyEventConstructor(replyType: String) =
    name == "<init>" && parameterTypes.size == 2 && parameterTypes[0].startsWith("L") &&
            parameterTypes[1].toString() == replyType
