/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ReplacementSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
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
 * Tapping a button shows the new level over the video for a moment, and keeps the buttons
 * visible for a while even if the other player controls fade out.
 * An optional reset button left of the minus button, and a long press on any of the
 * buttons, resets the level to 100%.
 * <p>
 * The buttons can be made larger, together with their tap area. They grow upwards and to the
 * left, so they never cover each other or the fullscreen button on their right.
 */
@SuppressWarnings("unused")
public class VideoVolumeButtons {

    private static final String LABEL_DOWN = "−"; // Minus sign.
    private static final String LABEL_UP = "+";
    private static final String LABEL_RESET = "\u21BA"; // Anticlockwise open circle arrow.
    private static final long SHOW_LEVEL_DURATION_MS = 1000;
    private static final long LEVEL_FADE_OUT_DURATION_MS = 200;
    /**
     * How long the buttons stay visible after the last tap.
     */
    private static final long KEEP_VISIBLE_DURATION_MS = 3000;

    private static final int MIN_STEP = 1;
    private static final int MAX_STEP = 50;

    private static final int MIN_SIZE = 100;
    private static final int MAX_SIZE = 200;

    /**
     * Text size of the button labels, before scaling.
     */
    private static final int LABEL_TEXT_SIZE_DP = 22;

    private static final int LEVEL_TEXT_SIZE_DP = 18;
    private static final int LEVEL_CORNER_RADIUS_DP = 16;
    private static final int LEVEL_BACKGROUND_COLOR = 0x99000000;
    /**
     * Middle of the level text, from the top of the player. Between the title and the play button.
     */
    private static final float LEVEL_VERTICAL_POSITION = 0.28f;

    private static WeakReference<TextView> downButtonRef = new WeakReference<>(null);
    private static WeakReference<TextView> upButtonRef = new WeakReference<>(null);
    private static WeakReference<TextView> resetButtonRef = new WeakReference<>(null);

    /**
     * Listener that keeps the pivots of the scaled buttons up to date,
     * removed when the buttons are created again for a new player.
     */
    @Nullable
    private static ViewTreeObserver.OnPreDrawListener pivotListener;
    private static WeakReference<ViewTreeObserver> pivotObserverRef = new WeakReference<>(null);

    private static WeakReference<TextView> levelViewRef = new WeakReference<>(null);
    private static WeakReference<ViewGroup> levelRootRef = new WeakReference<>(null);

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        try {
            if (LegacyPlayerControlsPatch.RESTORE_OLD_PLAYER_BUTTONS
                    || !Settings.VIDEO_VOLUME_BUTTONS.get()) {
                return;
            }

            // Buttons without an id are added to the left of all other buttons,
            // so add Up first to end up with [reset] [-] [+] from left to right.
            TextView up = PlayerOverlayButton.addTextButton(
                    controlsView,
                    null,
                    view -> changeLevel(view, +1),
                    view -> resetLevel(view)
            );
            TextView down = PlayerOverlayButton.addTextButton(
                    controlsView,
                    null,
                    view -> changeLevel(view, -1),
                    view -> resetLevel(view)
            );

            TextView reset = null;
            if (Settings.VIDEO_VOLUME_RESET_BUTTON.get()) {
                reset = PlayerOverlayButton.addTextButton(
                        controlsView,
                        null,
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

            applySize(getSize() / 100.0f);

            setLabels();
        } catch (Exception ex) {
            Logger.printException(() -> "VideoVolumeButtons initializeButton failure", ex);
        }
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
     * Scales the buttons together with their tap area, growing upwards and to the left.
     * The plus button keeps its right edge, so it never covers the fullscreen button on its
     * right, and each button to its left moves left to stay clear of the button on its right.
     * <p>
     * The overlay button layout sets the position and size of the buttons on every draw,
     * but not their scale and pivot, so the pivots are updated before each draw.
     */
    private static void applySize(float scale) {
        if (scale <= 1.0f) return;

        View anchor = null;
        for (TextView button : getButtonsRightToLeft()) {
            if (button == null) continue;
            button.setScaleX(scale);
            button.setScaleY(scale);
            // Drawn above, and so tapped before, any button it partly covers.
            button.setTranslationZ(1);
            if (anchor == null) anchor = button;
        }
        if (anchor == null) return;

        ViewTreeObserver oldObserver = pivotObserverRef.get();
        if (pivotListener != null && oldObserver != null && oldObserver.isAlive()) {
            oldObserver.removeOnPreDrawListener(pivotListener);
        }

        pivotListener = () -> {
            try {
                updatePivots(scale);
            } catch (Exception ex) {
                Logger.printDebug(() -> "updatePivots failure", ex);
            }
            return true;
        };
        ViewTreeObserver observer = anchor.getViewTreeObserver();
        observer.addOnPreDrawListener(pivotListener);
        pivotObserverRef = new WeakReference<>(observer);
    }

    /**
     * Sets each pivot so that the right edge of a scaled button moves left by a given shift.
     * The plus button keeps its right edge, and each button to its left shifts by as much
     * as the button on its right grew to the left.
     */
    private static void updatePivots(float scale) {
        final float growth = scale - 1;
        float shift = 0;

        for (TextView button : getButtonsRightToLeft()) {
            if (button == null) continue;
            final int width = button.getWidth();
            if (width == 0) return;
            final float extra = width * growth;

            // Right edge after scaling: width * scale - pivot * growth == width - shift
            setPivot(button, width + shift / growth);

            // The left edge moved left by shift + extra, the next button must clear it.
            shift += extra;
        }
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

    private static void setLabel(TextView button, String text) {
        button.setTextSize(TypedValue.COMPLEX_UNIT_PX, Dim.dp(LABEL_TEXT_SIZE_DP));
        SpannableString centered = new SpannableString(text);
        centered.setSpan(new CenteredTextSpan(), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        button.setText(centered);
    }

    /**
     * Draws text centered on its visible bounds, instead of on the font line.
     * Symbols such as the reset arrow come from a fallback font, and centering
     * on the line of the main font leaves them below the middle of the button.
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

        keepButtonsVisible();
        showLevel(view, percent);
    }

    /**
     * Keeps the volume buttons on screen after a tap, so the level can be changed further
     * without opening the player controls again.
     */
    private static void keepButtonsVisible() {
        for (TextView button : getButtonsRightToLeft()) {
            PlayerOverlayButton.keepVisible(button, KEEP_VISIBLE_DURATION_MS);
        }
    }

    /**
     * Shows the level over the video, above the play button, where the finger does not cover it.
     * It is drawn in the overlay of the window, so it takes no touches and stays visible
     * when the player controls fade out.
     */
    private static void showLevel(View button, int percent) {
        if (!(button.getRootView() instanceof ViewGroup root)) return;

        TextView levelView = levelViewRef.get();
        if (levelView == null || levelRootRef.get() != root) {
            removeLevelView();
            levelView = createLevelView(root.getContext());
            levelViewRef = new WeakReference<>(levelView);
            levelRootRef = new WeakReference<>(root);
        }

        levelView.setText(percent + "%");

        Rect player = new Rect();
        View playerView = root.findViewById(ResourceUtils.getIdentifier(
                ResourceType.ID, "inset_controls_overlay_wrapper"));
        if (playerView == null || !playerView.getGlobalVisibleRect(player) || player.isEmpty()) {
            player.set(0, 0, root.getWidth(), root.getHeight());
        }

        // Views in an overlay are not measured or positioned by their parent.
        final int unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        levelView.measure(unspecified, unspecified);
        final int width = levelView.getMeasuredWidth();
        final int height = levelView.getMeasuredHeight();
        final int left = player.centerX() - width / 2;
        final int top = player.top + Math.round(player.height() * LEVEL_VERTICAL_POSITION) - height / 2;

        if (levelView.getParent() == null) {
            root.getOverlay().add(levelView);
        }
        levelView.layout(left, top, left + width, top + height);
        levelView.invalidate();

        levelView.animate().cancel();
        levelView.setAlpha(1);
        levelView.animate()
                .alpha(0)
                .setStartDelay(SHOW_LEVEL_DURATION_MS)
                .setDuration(LEVEL_FADE_OUT_DURATION_MS)
                // Not called if the animation is canceled by another tap.
                .withEndAction(VideoVolumeButtons::removeLevelView);
    }

    private static void removeLevelView() {
        TextView levelView = levelViewRef.get();
        ViewGroup root = levelRootRef.get();
        if (levelView != null && root != null && levelView.getParent() != null) {
            root.getOverlay().remove(levelView);
        }
    }

    private static TextView createLevelView(Context context) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(LEVEL_BACKGROUND_COLOR);
        background.setCornerRadius(Dim.dp(LEVEL_CORNER_RADIUS_DP));

        TextView levelView = new TextView(context);
        levelView.setBackground(background);
        levelView.setTextColor(Color.WHITE);
        levelView.setTextSize(TypedValue.COMPLEX_UNIT_PX, Dim.dp(LEVEL_TEXT_SIZE_DP));
        levelView.setGravity(Gravity.CENTER);
        levelView.setSingleLine(true);
        levelView.setPadding(Dim.dp(14), Dim.dp(4), Dim.dp(14), Dim.dp(4));
        return levelView;
    }

    private static void setLabels() {
        TextView down = downButtonRef.get();
        TextView up = upButtonRef.get();
        TextView reset = resetButtonRef.get();
        if (down != null) setLabel(down, LABEL_DOWN);
        if (up != null) setLabel(up, LABEL_UP);
        if (reset != null) setLabel(reset, LABEL_RESET);
    }
}
