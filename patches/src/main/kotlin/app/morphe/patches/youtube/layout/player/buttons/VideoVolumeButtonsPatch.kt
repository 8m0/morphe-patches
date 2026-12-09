/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.player.buttons

import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.playservice.is_20_31_or_greater
import app.morphe.patches.youtube.misc.playservice.versionCheckPatch
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.video.volume.playerVolumeHookPatch
import java.util.logging.Logger

private const val SEEK_BAR_PREFERENCE =
    "app.morphe.extension.shared.settings.preference.SeekBarPreference"

private const val EXTENSION_BUTTONS =
    "Lapp/morphe/extension/youtube/videoplayer/VideoVolumeButtons;"

@Suppress("unused")
val videoVolumeButtonsPatch = patch(
    name = "Video volume buttons",
    description = "Adds an option to show player buttons that lower or raise the volume of the video " +
            "in small steps, independent of the system volume. Useful when a video is too loud " +
            "even at the lowest system volume. This patch works with YouTube 20.31 and newer.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        playerOverlayButtonsSettingsPatch,
        playerOverlayButtonsHookPatch,
        playerVolumeHookPatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        // Older versions always use the old player buttons, that the buttons are not added to.
        if (!is_20_31_or_greater) {
            Logger.getLogger(this::class.java.name).warning(
                "Video volume buttons requires YouTube 20.31 or newer"
            )
            return@execute
        }

        addPlayerOverlayPreferences(
            SwitchPreference("morphe_video_volume_buttons"),
            SwitchPreference("morphe_video_volume_reset_button", summary = true),
            NonInteractivePreference(
                key = "morphe_video_volume_step",
                tag = SEEK_BAR_PREFERENCE,
            ),
        )

        addPlayerBottomButton(EXTENSION_BUTTONS)
    }
}
