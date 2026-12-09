/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.patches.PlayerVolumePatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Two player overlay buttons that lower or raise the volume of the video stream itself,
 * independent of the Android system volume.
 * <p>
 * The level goes from 0% to 100%, where 100% is the unchanged stream volume.
 * It only lowers the volume, so a loud video can be made quieter than
 * the lowest system volume step. The level is remembered between videos.
 * <p>
 * Tapping a button shows the new level on that button for a moment.
 * Long pressing either button resets the level to 100%.
 */
@SuppressWarnings("unused")
public class VideoVolumeButtons {

    private static final String LABEL_DOWN = "−"; // Minus sign.
    private static final String LABEL_UP = "+";
    private static final long SHOW_LEVEL_DURATION_MS = 1500;

    private static final int MIN_STEP = 1;
    private static final int MAX_STEP = 50;

    private static WeakReference<TextView> downButtonRef = new WeakReference<>(null);
    private static WeakReference<TextView> upButtonRef = new WeakReference<>(null);

    /**
     * Incremented on each change, so only the latest change restores the button labels.
     */
    private static int labelGeneration;

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        try {
            if (LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS
                    || !Settings.VIDEO_VOLUME_BUTTONS.get()) {
                return;
            }

            // Buttons are added to the left of the previous button,
            // so add Up first to end up with [-] [+] from left to right.
            TextView up = PlayerOverlayButton.addButtonWithTextOverlay(
                    controlsView,
                    view -> changeLevel(view, +1),
                    view -> resetLevel(view)
            );
            TextView down = PlayerOverlayButton.addButtonWithTextOverlay(
                    controlsView,
                    view -> changeLevel(view, -1),
                    view -> resetLevel(view)
            );

            upButtonRef = new WeakReference<>(up);
            downButtonRef = new WeakReference<>(down);

            if (up != null) {
                up.setContentDescription(str("morphe_video_volume_up_button"));
            }
            if (down != null) {
                down.setContentDescription(str("morphe_video_volume_down_button"));
            }

            restoreLabels();
        } catch (Exception ex) {
            Logger.printException(() -> "VideoVolumeButtons initializeButton failure", ex);
        }
    }

    private static int getStep() {
        final int step = Settings.VIDEO_VOLUME_STEP.get();
        if (step < MIN_STEP || step > MAX_STEP) {
            Settings.VIDEO_VOLUME_STEP.resetToDefault();
            return Settings.VIDEO_VOLUME_STEP.defaultValue;
        }
        return step;
    }

    private static int getLevel() {
        return Math.round(PlayerVolumePatch.getUserMultiplier() * 100);
    }

    private static void changeLevel(View view, int direction) {
        try {
            final int step = getStep();
            final int current = getLevel();

            // Snap to the step grid, so 37% goes to 35% or 40% and not to 32% or 42%.
            int next = direction > 0
                    ? (current / step + 1) * step
                    : ((current + step - 1) / step - 1) * step;
            next = Math.max(0, Math.min(100, next));

            setLevel(view, next);
        } catch (Exception ex) {
            Logger.printException(() -> "changeLevel failure", ex);
        }
    }

    private static boolean resetLevel(View view) {
        try {
            setLevel(view, 100);
        } catch (Exception ex) {
            Logger.printException(() -> "resetLevel failure", ex);
        }
        return true;
    }

    private static void setLevel(View view, int percent) {
        Utils.verifyOnMainThread();

        Settings.VIDEO_VOLUME_PERCENT.save(percent);
        PlayerVolumePatch.setUserMultiplier(percent / 100.0f);

        showLevel(view, percent);
    }

    /**
     * Shows the level on the tapped button, then restores the - and + labels.
     */
    private static void showLevel(View view, int percent) {
        restoreLabels();
        if (view instanceof TextView textView) {
            textView.setText(percent + "%");
        }

        final int generation = ++labelGeneration;
        Utils.runOnMainThreadDelayed(() -> {
            if (generation == labelGeneration) {
                restoreLabels();
            }
        }, SHOW_LEVEL_DURATION_MS);
    }

    private static void restoreLabels() {
        TextView down = downButtonRef.get();
        TextView up = upButtonRef.get();
        if (down != null) down.setText(LABEL_DOWN);
        if (up != null) up.setText(LABEL_UP);
    }
}
