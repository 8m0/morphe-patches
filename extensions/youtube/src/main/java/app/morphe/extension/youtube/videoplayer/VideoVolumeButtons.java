/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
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
 * An optional reset button left of the minus button, and a long press on any of the
 * buttons, resets the level to 100%.
 * <p>
 * A small speaker icon above the buttons, the icon of the Mute button, shows what they are for.
 * <p>
 * The buttons can be made larger, together with their tap area. The minus button grows
 * to the left and the plus button to the right, so they never cover each other,
 * and all stay on screen.
 */
@SuppressWarnings("unused")
public class VideoVolumeButtons {

    private static final String LABEL_DOWN = "−"; // Minus sign.
    private static final String LABEL_UP = "+";
    private static final String LABEL_RESET = "\u21BA"; // Anticlockwise open circle arrow.
    private static final long SHOW_LEVEL_DURATION_MS = 1500;

    private static final int MIN_STEP = 1;
    private static final int MAX_STEP = 50;

    private static final int MIN_SIZE = 100;
    private static final int MAX_SIZE = 200;

    /**
     * Text sizes of the - and + labels and of the level, before scaling.
     * The labels are single characters, so they can be larger than the level text.
     */
    private static final int LABEL_TEXT_SIZE_DP = 22;
    private static final int LEVEL_TEXT_SIZE_DP = 14;

    /**
     * Size of the speaker icon above the buttons, and its gap to them, before scaling.
     */
    private static final int ICON_SIZE_DP = 16;
    private static final int ICON_GAP_DP = 2;

    private static WeakReference<TextView> downButtonRef = new WeakReference<>(null);
    private static WeakReference<TextView> upButtonRef = new WeakReference<>(null);
    private static WeakReference<TextView> resetButtonRef = new WeakReference<>(null);
    private static WeakReference<ImageView> iconRef = new WeakReference<>(null);

    /**
     * Listener that keeps the pivots of the scaled buttons and the icon position up to date,
     * removed when the buttons are created again for a new player.
     */
    @Nullable
    private static ViewTreeObserver.OnPreDrawListener pivotListener;
    private static WeakReference<ViewTreeObserver> pivotObserverRef = new WeakReference<>(null);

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

            final float scale = getSize() / 100.0f;
            iconRef = new WeakReference<>(addIcon(up != null ? up : down, scale));
            applySize(scale);

            restoreLabels();
        } catch (Exception ex) {
            Logger.printException(() -> "VideoVolumeButtons initializeButton failure", ex);
        }
    }

    /**
     * Adds the speaker icon to the same container as the buttons.
     * It is not tappable, and is positioned above the buttons before each draw.
     */
    @Nullable
    private static ImageView addIcon(@Nullable View button, float scale) {
        if (button == null || !(button.getParent() instanceof ViewGroup parent)) return null;

        ImageView icon = new ImageView(button.getContext());
        // The speaker icon of the Mute button, in the chosen player icon style.
        icon.setImageResource(PlayerIcons.id("morphe_mute_video_button_off"));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setClickable(false);
        icon.setFocusable(false);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setTranslationZ(1);

        // The default layout params, as the container requires its own type.
        parent.addView(icon);
        final int size = (int) (Dim.dp(ICON_SIZE_DP) * scale);
        ViewGroup.LayoutParams params = icon.getLayoutParams();
        params.width = size;
        params.height = size;
        icon.setLayoutParams(params);
        icon.setVisibility(View.GONE); // Until it is positioned.
        return icon;
    }

    private static int getSize() {
        final int size = Settings.VIDEO_VOLUME_BUTTONS_SIZE.get();
        if (size < MIN_SIZE || size > MAX_SIZE) {
            Settings.VIDEO_VOLUME_BUTTONS_SIZE.resetToDefault();
            return Settings.VIDEO_VOLUME_BUTTONS_SIZE.defaultValue;
        }
        return size;
    }

    /**
     * The buttons from right to left: plus, minus, reset. Missing buttons are null.
     */
    private static TextView[] getButtonsRightToLeft() {
        return new TextView[]{upButtonRef.get(), downButtonRef.get(), resetButtonRef.get()};
    }

    /**
     * Scales the buttons together with their tap area, growing upwards. The plus button grows
     * to the right and the buttons left of it grow to the left, so they never cover each other.
     * If there is not enough room on the right for the plus button, such as at the screen edge,
     * all buttons grow further to the left instead, so the plus button stays on screen.
     * <p>
     * The overlay button layout sets the position and size of the buttons on every draw,
     * but not their scale and pivot, so the pivots are updated before each draw.
     */
    private static void applySize(float scale) {
        View anchor = null;
        for (TextView button : getButtonsRightToLeft()) {
            if (button == null) continue;
            if (scale > 1.0f) {
                button.setScaleX(scale);
                button.setScaleY(scale);
                // Drawn above, and so tapped before, any button it partly covers.
                button.setTranslationZ(1);
            }
            if (anchor == null) anchor = button;
        }
        if (anchor == null) return;

        ViewTreeObserver oldObserver = pivotObserverRef.get();
        if (pivotListener != null && oldObserver != null && oldObserver.isAlive()) {
            oldObserver.removeOnPreDrawListener(pivotListener);
        }

        pivotListener = () -> {
            try {
                if (scale > 1.0f) {
                    updatePivots(scale);
                }
                updateIcon(scale);
            } catch (Exception ex) {
                Logger.printDebug(() -> "Video volume buttons layout failure", ex);
            }
            return true;
        };
        ViewTreeObserver observer = anchor.getViewTreeObserver();
        observer.addOnPreDrawListener(pivotListener);
        pivotObserverRef = new WeakReference<>(observer);
    }

    /**
     * Sets each pivot so that the right edge of a scaled button moves left by a given shift.
     * The plus button grows right as far as the room allows, and each button to its left
     * shifts by as much as the button on its right grew to the left.
     */
    private static void updatePivots(float scale) {
        final float growth = scale - 1;
        boolean first = true;
        float shift = 0;

        for (TextView button : getButtonsRightToLeft()) {
            if (button == null) continue;
            final int width = button.getWidth();
            if (width == 0) return;
            final float extra = width * growth;

            if (first) {
                first = false;
                float roomRight = extra;
                if (button.getParent() instanceof View parent) {
                    roomRight = parent.getWidth() - (button.getX() + width);
                }
                shift = -Math.max(0, Math.min(extra, roomRight));
            }

            // Right edge after scaling: width * scale - pivot * growth == width - shift
            setPivot(button, width + shift / growth);

            // The left edge moved left by shift + extra, the next button must clear it.
            shift += extra;
        }
    }

    /**
     * Centers the icon above the buttons as they are drawn, scaled,
     * and shows it only while the buttons are shown.
     */
    private static void updateIcon(float scale) {
        ImageView icon = iconRef.get();
        if (icon == null) return;

        float left = Float.MAX_VALUE;
        float right = -Float.MAX_VALUE;
        float top = Float.MAX_VALUE;
        View shownButton = null;
        for (TextView button : getButtonsRightToLeft()) {
            if (button == null || button.getVisibility() != View.VISIBLE || button.getWidth() == 0) {
                continue;
            }
            shownButton = button;
            // Bounds as drawn, including the scale around the pivot.
            final float buttonLeft = button.getX() + button.getPivotX() * (1 - scale);
            final float buttonTop = button.getY() + button.getPivotY() * (1 - scale);
            left = Math.min(left, buttonLeft);
            right = Math.max(right, buttonLeft + button.getWidth() * scale);
            top = Math.min(top, buttonTop);
        }

        if (shownButton == null) {
            if (icon.getVisibility() != View.GONE) icon.setVisibility(View.GONE);
            return;
        }

        final float x = (left + right - icon.getWidth()) / 2;
        final float y = top - icon.getHeight() - Dim.dp(ICON_GAP_DP) * scale;
        if (icon.getX() != x) icon.setX(x);
        if (icon.getY() != y) icon.setY(y);
        final float alpha = shownButton.getAlpha();
        if (icon.getAlpha() != alpha) icon.setAlpha(alpha);
        if (icon.getVisibility() != View.VISIBLE) icon.setVisibility(View.VISIBLE);
    }

    private static void setPivot(View view, float pivotX) {
        if (view.getPivotX() != pivotX) {
            view.setPivotX(pivotX);
        }
        final float pivotY = view.getHeight();
        if (view.getPivotY() != pivotY) {
            view.setPivotY(pivotY);
        }
    }

    private static void setText(TextView button, String text, int textSizeDp) {
        button.setTextSize(TypedValue.COMPLEX_UNIT_PX, Dim.dp(textSizeDp));
        button.setText(text);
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
}
