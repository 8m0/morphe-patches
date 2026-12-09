/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ReplacementSpan;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch;
import app.morphe.extension.youtube.patches.PlayerVolumePatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Player overlay buttons that lower or raise the volume of the video stream itself,
 * independent of the Android system volume.
 * <p>
 * The level goes from 0% to 100%, where 100% is the unchanged stream volume.
 * It only lowers the volume, so a loud video can be made quieter than
 * the lowest system volume step. The level is remembered between videos.
 * <p>
 * Tapping a button shows the new level on that button for a moment.
 * An optional reset button left of the minus button, and a long press on any of the
 * buttons, resets the level to 100%.
 */
@SuppressWarnings("unused")
public class VideoVolumeButtons {

    private static final String LABEL_DOWN = "\u2212"; // Minus sign.
    private static final String LABEL_UP = "+";
    private static final String LABEL_RESET = "\u21BA"; // Anticlockwise open circle arrow.
    private static final long SHOW_LEVEL_DURATION_MS = 1500;

    private static final int MIN_STEP = 1;
    private static final int MAX_STEP = 50;

    /**
     * The unchanged stream volume, in percent.
     */
    private static final int FULL_LEVEL = 100;

    /**
     * Text sizes of the button labels and of the level.
     * The labels are single characters, so they can be larger than the level text.
     */
    private static final int LABEL_TEXT_SIZE_DP = 22;
    private static final int LEVEL_TEXT_SIZE_DP = 14;

    private static WeakReference<TextView> downButtonRef = new WeakReference<>(null);
    private static WeakReference<TextView> upButtonRef = new WeakReference<>(null);
    private static WeakReference<TextView> resetButtonRef = new WeakReference<>(null);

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
            // so add Up first to end up with [reset] [-] [+] from left to right.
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
            TextView reset = null;
            if (Settings.VIDEO_VOLUME_RESET_BUTTON.get()) {
                reset = PlayerOverlayButton.addButtonWithTextOverlay(
                        controlsView,
                        view -> resetLevel(view),
                        view -> resetLevel(view)
                );
            }

            upButtonRef = new WeakReference<>(up);
            downButtonRef = new WeakReference<>(down);
            resetButtonRef = new WeakReference<>(reset);

            if (up != null) {
                up.setContentDescription(str("morphe_video_volume_up_button"));
            }
            if (down != null) {
                down.setContentDescription(str("morphe_video_volume_down_button"));
            }
            if (reset != null) {
                reset.setContentDescription(str("morphe_video_volume_reset_button"));
            }

            restoreLabels();
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }

    private static int getStep() {
        // An imported setting is not limited by the slider, and a step of 0 cannot change the level.
        return Math.max(MIN_STEP, Math.min(MAX_STEP, Settings.VIDEO_VOLUME_STEP.get()));
    }

    private static int getLevel() {
        return Math.round(PlayerVolumePatch.getUserMultiplier() * FULL_LEVEL);
    }

    private static void changeLevel(View view, int direction) {
        try {
            final int step = getStep();
            final int current = getLevel();

            // Snap to the step grid, so 37% goes to 35% or 40% and not to 32% or 42%.
            int next = direction > 0
                    ? (current / step + 1) * step
                    : ((current + step - 1) / step - 1) * step;
            next = Math.max(0, Math.min(FULL_LEVEL, next));

            setLevel(view, next);
        } catch (Exception ex) {
            Logger.printException(() -> "changeLevel failure", ex);
        }
    }

    private static boolean resetLevel(View view) {
        try {
            setLevel(view, FULL_LEVEL);
        } catch (Exception ex) {
            Logger.printException(() -> "resetLevel failure", ex);
        }
        return true;
    }

    private static void setLevel(View view, int percent) {
        Utils.verifyOnMainThread();

        Settings.VIDEO_VOLUME_PERCENT.save(percent);
        PlayerVolumePatch.setUserMultiplier(percent / (float) FULL_LEVEL);

        showLevel(view, percent);
    }

    /**
     * Shows the level on the tapped button, then restores the button labels.
     */
    private static void showLevel(View view, int percent) {
        restoreLabels();
        if (view instanceof TextView textView) {
            setText(textView, percent + "%", LEVEL_TEXT_SIZE_DP);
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
        TextView reset = resetButtonRef.get();
        if (down != null) setText(down, LABEL_DOWN, LABEL_TEXT_SIZE_DP);
        if (up != null) setText(up, LABEL_UP, LABEL_TEXT_SIZE_DP);
        if (reset != null) setText(reset, LABEL_RESET, LABEL_TEXT_SIZE_DP);
    }

    private static void setText(TextView button, String text, int textSizeDp) {
        button.setTextSize(TypedValue.COMPLEX_UNIT_PX, Dim.dp(textSizeDp));
        SpannableString centered = new SpannableString(text);
        centered.setSpan(new CenteredTextSpan(), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        button.setText(centered);
    }

    /**
     * Draws text centered on its visible bounds, instead of on the font line.
     * The reset arrow comes from a fallback font, and centering it
     * on the line of the main font leaves it below the middle of the button.
     */
    private static class CenteredTextSpan extends ReplacementSpan {
        private final Rect bounds = new Rect();

        @Override
        public int getSize(@NonNull Paint paint, CharSequence text, int start, int end,
                           @Nullable Paint.FontMetricsInt fontMetrics) {
            if (fontMetrics != null) {
                Paint.FontMetricsInt metrics = paint.getFontMetricsInt();
                fontMetrics.ascent = metrics.ascent;
                fontMetrics.descent = metrics.descent;
                fontMetrics.top = metrics.top;
                fontMetrics.bottom = metrics.bottom;
                fontMetrics.leading = metrics.leading;
            }
            return Math.round(paint.measureText(text, start, end));
        }

        @Override
        public void draw(@NonNull Canvas canvas, CharSequence text, int start, int end, float x,
                         int top, int y, int bottom, @NonNull Paint paint) {
            paint.getTextBounds(text.toString(), start, end, bounds);
            // Baseline that puts the middle of the visible text in the middle of the line.
            final float baseline = (top + bottom) / 2f - bounds.exactCenterY();
            // Horizontally centered on the visible text too, the advance width can differ.
            final float drawX = x + (paint.measureText(text, start, end) - bounds.width()) / 2f
                    - bounds.left;
            canvas.drawText(text, start, end, drawX, baseline, paint);
        }
    }
}
