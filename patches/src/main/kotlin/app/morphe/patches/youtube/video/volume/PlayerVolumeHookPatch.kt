/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.volume

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.patch.patch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.util.findInstructionIndicesReversed
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.logging.Logger

internal const val PLAYER_VOLUME_CLASS_DESCRIPTOR =
    "Lapp/morphe/extension/youtube/patches/PlayerVolumePatch;"

// Scales the video playback volume at the ExoPlayer audio sink.
internal val playerVolumeHookPatch = patch(
    description = "Hooks AudioSink setVolume and AudioTrack wrapper constructor to adjust video playback volume."
) {
    dependsOn(sharedExtensionPatch)

    execute {
        // Modifies the volume value passed into the public AudioSink setVolume;
        AudioSinkSetVolumeFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p0, p1 }, $PLAYER_VOLUME_CLASS_DESCRIPTOR->getAudioMultiplier(Ljava/lang/Object;F)F
                move-result p1
            """
        )

        // The AudioSink sets the volume of each new AudioTrack, such as after seeking, from its volume
        // field. The field is only updated by setVolume, so read the current volume instead.
        // setVolume itself is skipped, as it compares the field with the already modified parameter.
        val setVolumeMethod = AudioSinkSetVolumeFingerprint.method
        val volumeField = AudioSinkSetVolumeFingerprint.instructionMatches.first().fieldReference
        var replacedFieldReads = false

        AudioSinkSetVolumeFingerprint.classDef.methods.forEach { method ->
            if (method == setVolumeMethod) return@forEach

            method.findInstructionIndicesReversed(
                fieldAccess(opcode = Opcode.IGET, reference = volumeField)
            ).forEach { index ->
                val instruction = method.getInstruction<TwoRegisterInstruction>(index)
                method.replaceInstruction(
                    index,
                    "invoke-static { v${instruction.registerB} }, " +
                            "$PLAYER_VOLUME_CLASS_DESCRIPTOR->getSinkVolume(Ljava/lang/Object;)F"
                )
                method.addInstruction(index + 1, "move-result v${instruction.registerA}")
                replacedFieldReads = true
            }
        }

        if (!replacedFieldReads) {
            Logger.getLogger(this::class.java.name).warning(
                "Player volume: AudioSink volume field reads not found, " +
                        "the volume may briefly be wrong after seeking."
            )
        }

        // Captures the AudioTrack reference for immediate re-application.
        AudioTrackWrapperInitFingerprint.method.addInstruction(
            0,
            "invoke-static { p1 }, $PLAYER_VOLUME_CLASS_DESCRIPTOR->setAudioTrack(Landroid/media/AudioTrack;)V"
        )
    }
}
