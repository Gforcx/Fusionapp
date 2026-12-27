package fr.roaddeck.launcher;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.util.Locale;
import org.json.JSONObject;

/**
 * Opt-in Android keyboard for a Waze destination on the left. Never requests
 * surrounding text, selections, extracted text, predictions or clipboard data.
 * The only editable content is in Waze's own editor.
 */
public final class RoadKeysService extends InputMethodService {
    private static final String[] LETTERS = {"azertyuiop", "qsdfghjklm", "wxcvbn"};
    private static final String[] ACCENTS = {"éèêëàâäîïô", "öùûüçœæÿñß", ".,/():"};
    private final Handler main = new Handler(Looper.getMainLooper());
    private final int[] location = new int[2];
    private final Rect bounds = new Rect();
    private Dock dock;
    private LinearLayout board;
    private OverlayPalette palette;
    private boolean showing, closing, accents, shift, switching;
    private float unit;
    private int gap;
    private long placementDeadline, dismissUntil;

    @Override public boolean onEvaluateFullscreenMode() { return false; }
    @Override public boolean onEvaluateInputViewShown() { return true; }

    @Override public void onConfigureWindow(Window window, boolean fullscreen, boolean candidatesOnly) {
        super.onConfigureWindow(window, false, candidatesOnly);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
        window.setDimAmount(0f);
        window.setWindowAnimations(0);
    }

    @Override public View onCreateInputView() {
        dock = new Dock();
        board = new LinearLayout(this);
        board.setOrientation(LinearLayout.VERTICAL);
        board.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        board.setVisibility(View.INVISIBLE);
        dock.addView(board);
        return dock;
    }

    /** Android uses these values in window coordinates. Reserve no vertical strip
     * across the map; only the measured keys on the right accept touches. */
    @Override public void onComputeInsets(Insets out) {
        super.onComputeInsets(out);
        Window window = getWindow().getWindow();
        int bottom = window == null ? 0 : window.getDecorView().getHeight();
        out.contentTopInsets = out.visibleTopInsets = bottom;
        out.touchableInsets = Insets.TOUCHABLE_INSETS_REGION;
        out.touchableRegion.setEmpty();
        if (showing && board != null && board.getVisibility() == View.VISIBLE && board.getWidth() > 0) {
            dock.getLocationInWindow(location);
            out.touchableRegion.set(location[0] + board.getLeft(), location[1] + board.getTop(),
                    location[0] + board.getRight(), location[1] + board.getBottom());
        }
    }

    static boolean accepts(EditorInfo info) {
        if (info == null || !"com.waze".equals(info.packageName)
                || (info.inputType & InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false;
        int variant = info.inputType & InputType.TYPE_MASK_VARIATION;
        return variant == InputType.TYPE_TEXT_VARIATION_NORMAL
                || variant == InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS
                || variant == InputType.TYPE_TEXT_VARIATION_FILTER;
    }

    static Rect rightPane(JSONObject state) {
        if (!state.optBoolean("active") || state.optBoolean("startupPending")
                || !state.optBoolean("serviceConnected") || !state.optBoolean("dividerObserved")) return null;
        int w = state.optInt("screenWidth"), h = state.optInt("screenHeight");
        JSONObject panel = state.optJSONObject("panelBounds"), map = state.optJSONObject("wazeBounds");
        if (w < h || panel == null || map == null || map.optInt("right") <= map.optInt("left")
                || map.optInt("right") > panel.optInt("left")) return null;
        Rect r = new Rect(panel.optInt("left"), panel.optInt("top"),
                panel.optInt("right"), panel.optInt("bottom"));
        if (r.left < 0 || r.top < 0 || r.right > w || r.bottom > h || r.centerX() <= w / 2) return null;
        JSONObject bars = state.optJSONObject("barStableInsets");
        if (bars != null) {
            r.top = Math.max(r.top, bars.optInt("top"));
            r.right = Math.min(r.right, w - bars.optInt("right"));
            r.bottom = Math.min(r.bottom, h - bars.optInt("bottom"));
        }
        return r.width() < 260 || r.height() < 190 ? null : r;
    }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        reset();
        // An editor action can move focus to a non-editor before Android
        // delivers the pending hide. Never select another system keyboard
        // because of that transient, empty input connection.
        if (noEditor(info) || ("com.waze".equals(info.packageName)
                && SystemClock.uptimeMillis() < dismissUntil)) {
            requestHideSelf(0);
            return;
        }
        if (!accepts(info)) {
            main.post(this::regularKeyboard);
            return;
        }
        palette = OverlayPalette.read(this);
        showing = true;
        // A new search Activity may have a fresh window ID. Keep the keyboard
        // invisible while the coordinator verifies the replacement.
        placementDeadline = SystemClock.uptimeMillis() + 700;
        layoutCheck.run();
    }

    private static boolean noEditor(EditorInfo info) {
        return info == null || info.packageName == null
                || (info.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_NULL;
    }

    private final Runnable layoutCheck = new Runnable() {
        @Override public void run() {
            if (!showing || closing) return;
            boolean allowed = accepts(getCurrentInputEditorInfo());
            JSONObject split = SplitScreenService.snapshot(RoadKeysService.this);
            Rect next = allowed ? rightPane(split) : null;
            if (next == null) {
                if (allowed && bounds.isEmpty() && split.optBoolean("serviceConnected")
                        && split.optBoolean("dividerObserved") && !split.optBoolean("startupPending")
                        && SystemClock.uptimeMillis() < placementDeadline) {
                    main.postDelayed(this, 80);
                    return;
                }
                regularKeyboard();
                return;
            }
            if (!next.equals(bounds)) {
                boolean entering = bounds.isEmpty();
                bounds.set(next);
                unit = Math.min(getResources().getDisplayMetrics().density,
                        Math.min(bounds.width() / 460f, bounds.height() / 320f));
                gap = Math.max(1, Math.round(3 * unit));
                build();
                board.setVisibility(View.VISIBLE);
                if (entering) {
                    board.setAlpha(.2f);
                    board.setTranslationY(55 * unit);
                    board.animate().alpha(1).translationY(0).setDuration(185)
                            .setInterpolator(new DecelerateInterpolator()).start();
                }
                dock.requestLayout();
            }
            main.postDelayed(this, 350);
        }
    };

    /** A transparent MATCH_PARENT host. The absolute right task may move as the
     * divider is dragged. No percentage of the display is assumed. */
    private final class Dock extends FrameLayout {
        Dock() {
            super(RoadKeysService.this);
            setBackgroundColor(Color.TRANSPARENT);
            setClickable(false);
        }
        @Override protected void onMeasure(int ws, int hs) {
            int width = MeasureSpec.getSize(ws);
            int want = Math.max(1, Math.min(bounds.height() - 4 * gap, Math.round(.82f * bounds.width())));
            int height = resolveSize(want, hs);
            setMeasuredDimension(width, height);
            int cardWidth = Math.max(1, Math.min(width, bounds.width()) - 4 * gap);
            board.measure(MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(Math.max(1, Math.min(height, want) - 2 * gap), MeasureSpec.EXACTLY));
        }
        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            getLocationOnScreen(location);
            int x = bounds.left + gap * 2 - location[0];
            int y = Math.max(0, Math.min(getHeight(), bounds.bottom - location[1]) - gap - board.getMeasuredHeight());
            board.layout(x, y, x + board.getMeasuredWidth(), y + board.getMeasuredHeight());
        }
    }

    private void build() {
        board.removeAllViews();
        board.setBackground(shape(palette.background, 19, true));
        board.setPadding(2 * gap, gap, 2 * gap, 2 * gap);
        LinearLayout row = row(.76f);
        key(row, "Clavier", "Changer de clavier", 2.4f, false, this::picker);
        key(row, "←", "Curseur à gauche", 1.4f, false, () -> send(KeyEvent.KEYCODE_DPAD_LEFT));
        key(row, "→", "Curseur à droite", 1.4f, false, () -> send(KeyEvent.KEYCODE_DPAD_RIGHT));
        key(row, "Fermer  ×", "Fermer le clavier", 2.4f, false, this::closeBoard);
        letters(row(.90f), "1234567890");
        String[] page = accents ? ACCENTS : LETTERS;
        letters(row(1), page[0]);
        letters(row(1), page[1]);
        row = row(1);
        key(row, "⇧", "Majuscules", 2, shift, () -> { shift = !shift; build(); });
        letters(row, page[2]);
        key(row, "⌫", "Effacer", 2, false, () -> send(KeyEvent.KEYCODE_DEL));
        row = row(1.05f);
        key(row, accents ? "ABC" : "é à ç", accents ? "Lettres" : "Accents", 1.55f, accents,
                () -> { accents = !accents; build(); });
        letters(row, "-'");
        key(row, "Espace", "Espace", 3.4f, false, () -> commit(" "));
        letters(row, ".");
        key(row, "Chercher", "Rechercher", 2.55f, true, this::search);
    }

    private LinearLayout row(float weight) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false);
        board.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, weight));
        return row;
    }
    private void letters(LinearLayout row, String text) {
        for (int i=0; i<text.length(); i++) {
            String symbol = text.substring(i, i + 1);
            String letter = shift ? symbol.toUpperCase(Locale.FRENCH) : symbol;
            key(row, letter, letter, 1, false, () -> commit(letter));
        }
    }
    private GradientDrawable shape(int color, int radius, boolean stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(unit * radius);
        if (stroke) bg.setStroke(Math.max(1, gap / 2), palette.panelEdge);
        return bg;
    }
    private void key(LinearLayout row, String label, String description, float weight, boolean active, Runnable action) {
        Button key = new Button(this);
        key.setStateListAnimator(null);
        key.setAllCaps(false);
        key.setText(label);
        key.setContentDescription(description);
        key.setSingleLine();
        key.setMinHeight(0);
        key.setMinWidth(0);
        key.setMinimumWidth(0);
        key.setMinimumHeight(0);
        key.setPadding(gap, 0, gap, 0);
        key.setGravity(Gravity.CENTER);
        key.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        key.setTextColor(active ? palette.previewInk : palette.networkText);
        key.setAutoSizeTextTypeUniformWithConfiguration(8, Math.max(12,
                Math.round(unit * (label.length() == 1 ? 25 : 16))), 1, TypedValue.COMPLEX_UNIT_PX);
        key.setBackground(new RippleDrawable(ColorStateList.valueOf(0x55ffffff),
                shape(active ? palette.previewFill : palette.panelEdge, 10, false), null));
        key.setOnClickListener(v -> { if (showing && !closing) action.run(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
        lp.setMargins(gap,gap,gap,gap);
        row.addView(key, lp);
    }

    /** Never deliver a stale tap if focus has moved since the last frame. */
    private InputConnection destination() {
        if (!showing || closing || !accepts(getCurrentInputEditorInfo())
                || rightPane(SplitScreenService.snapshot(this)) == null) return null;
        return getCurrentInputConnection();
    }
    private void commit(String value) {
        InputConnection input = destination();
        if (input == null) return;
        input.commitText(value, 1);
        if (shift) { shift = false; build(); }
    }
    private void send(int keyCode) {
        if (destination() != null) sendDownUpKeyEvents(keyCode);
    }
    private void search() {
        InputConnection input = destination();
        if (input == null) return;
        int action = getCurrentInputEditorInfo().imeOptions & EditorInfo.IME_MASK_ACTION;
        dismissUntil = SystemClock.uptimeMillis() + 380;
        if (action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED
                || !input.performEditorAction(action)) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
        closeBoard();
    }
    @Override public boolean onKeyDown(int code, KeyEvent event) {
        if (code != KeyEvent.KEYCODE_BACK || !showing) return super.onKeyDown(code, event);
        if (event.getRepeatCount() == 0) event.startTracking();
        return true;
    }
    @Override public boolean onKeyUp(int code, KeyEvent event) {
        if (code != KeyEvent.KEYCODE_BACK || !showing) return super.onKeyUp(code, event);
        if (!event.isCanceled()) closeBoard();
        return true;
    }
    private void closeBoard() {
        if (closing || !showing) return;
        closing = true;
        board.animate().alpha(0).translationY(55 * unit).setDuration(135)
                .setInterpolator(new AccelerateInterpolator()).start();
        main.postDelayed(() -> { if (closing) requestHideSelf(0); }, 145);
    }
    private void picker() {
        InputMethodManager manager = getSystemService(InputMethodManager.class);
        if (manager != null) manager.showInputMethodPicker();
    }
    @SuppressWarnings("deprecation")
    private void regularKeyboard() {
        if (switching) return;
        switching = true;
        showing = false;
        board.setVisibility(View.INVISIBLE);
        EditorInfo info=getCurrentInputEditorInfo();
        if (noEditor(info) || ("com.waze".equals(info.packageName)
                && SystemClock.uptimeMillis() < dismissUntil)) {
            requestHideSelf(0);
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                if (switchToPreviousInputMethod()) return;
            } else {
                InputMethodManager manager = getSystemService(InputMethodManager.class);
                if (manager != null && manager.switchToLastInputMethod(
                        getWindow().getWindow().getAttributes().token)) return;
            }
        } catch (RuntimeException unavailable) { /* show the platform picker below */ }
        requestHideSelf(0);
        picker();
    }
    private void reset() {
        main.removeCallbacksAndMessages(null);
        showing = switching = closing = shift = accents = false;
        bounds.setEmpty();
        if (board != null) {
            board.animate().cancel();
            board.setVisibility(View.INVISIBLE);
            board.setTranslationY(0);
            board.setAlpha(1);
        }
    }
    @Override public void onFinishInputView(boolean finishingInput) {
        reset();
        super.onFinishInputView(finishingInput);
    }
    @Override public void onDestroy() {
        reset();
        super.onDestroy();
    }
}
