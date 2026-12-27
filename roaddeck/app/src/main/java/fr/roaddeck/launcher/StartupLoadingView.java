package fr.roaddeck.launcher;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Native, opaque startup curtain. Its message is supplied by the real window coordinator;
 * the moving ornament is deliberately indeterminate and never reports invented progress.
 * The caller owns the window and the timeout, and must call destroy when discarding it.
 */
public final class StartupLoadingView extends FrameLayout {
    private static final long CYCLE_NANOS = 4_400_000_000L;
    private static final long SOFTWARE_FRAME_NANOS = 33_333_333L;
    private final float density;
    private final BackdropView backdrop;
    private final LogoView logo;
    private final RailView rail;
    private final LinearLayout content;
    private final TextView title, subtitle, stage;
    private final Button cancel;
    private boolean destroyed, callbackPosted, attached, aggregatedVisible = true;
    private long lastFrame = Long.MIN_VALUE;
    private float animationPhase;
    private int layoutSize = -1, contentWidth = -1;

    private final Choreographer.FrameCallback animation = new Choreographer.FrameCallback() {
        @Override public void doFrame(long timeNanos) {
            callbackPosted = false;
            if (!shouldAnimate()) return;
            onAnimationFrame(timeNanos);
            scheduleAnimation();
        }
    };

    public StartupLoadingView(Context context, Runnable onCancel) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        setBackgroundColor(0xff090d19);
        // During setup, taps outside the explicit cancel action must not hit a moving app.
        setClickable(true);
        setFocusable(false);
        backdrop = new BackdropView(context);
        addView(backdrop, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        addView(content, new LayoutParams(dp(560), LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        logo = new LogoView(context);
        content.addView(logo, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(144)));
        title = label("CHEVROLET", 0xfff1f5fb, 32);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(0.15f);
        title.setTextScaleX(1.05f);
        title.setMaxLines(1);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        content.addView(title, columnParams(14));
        subtitle = label("AVEO", 0xffffce7b, 18);
        subtitle.setLetterSpacing(0.45f);
        subtitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        content.addView(subtitle, columnParams(8));
        stage = label("Connexion à Waze…", 0xffc7d1df, 17);
        stage.setMaxLines(2);
        stage.setMinLines(2);
        stage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(stage, columnParams(26));
        rail = new RailView(context);
        LinearLayout.LayoutParams railParams = new LinearLayout.LayoutParams(dp(152), dp(10));
        railParams.topMargin = dp(14);
        content.addView(rail, railParams);

        cancel = new Button(context);
        cancel.setText("Annuler");
        cancel.setContentDescription("Annuler le démarrage");
        cancel.setAllCaps(false);
        cancel.setTextColor(0xffc5d0df);
        cancel.setTextSize(15);
        cancel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        cancel.setMinimumWidth(0);
        cancel.setMinWidth(0);
        cancel.setMinimumHeight(dp(48));
        cancel.setMinHeight(dp(48));
        cancel.setPadding(dp(24), 0, dp(24), 0);
        GradientDrawable buttonBackground = new GradientDrawable();
        buttonBackground.setColor(0xff101825);
        buttonBackground.setCornerRadius(dp(24));
        buttonBackground.setStroke(dp(1), 0xff323f52);
        cancel.setBackground(new RippleDrawable(ColorStateList.valueOf(0x447491b0),
                buttonBackground, null));
        cancel.setStateListAnimator(null);
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(dp(132), dp(48));
        cancelParams.topMargin = dp(24);
        content.addView(cancel, cancelParams);
        cancel.setOnClickListener(view -> {
            if (destroyed || !cancel.isEnabled()) return;
            cancel.setEnabled(false);
            if (onCancel != null) onCancel.run();
        });
    }

    /** Stage names describe actual work; no timer-driven change to these labels. */
    public void setStage(String text) {
        if (destroyed) return;
        String value = text == null || text.trim().isEmpty() ? "Préparation de Waze…" : text;
        if (!value.contentEquals(stage.getText())) stage.setText(value);
    }

    /** Stop all frame callbacks before releasing this view or its overlay window. */
    public void destroy() {
        destroyed = true;
        stopAnimation();
        cancel.setOnClickListener(null);
    }

    @Override public void draw(Canvas canvas) {
        super.draw(canvas);
        // The curtain is an opaque surface, including after all translucent glows,
        // antialiased text and child views have been composited. The API 29 software
        // renderer can round a SRC_OVER result to alpha 254; an opaque backing pass
        // fills that residual transparency without painting over the artwork.
        if (!canvas.isHardwareAccelerated()) canvas.drawColor(0xff090d19, PorterDuff.Mode.DST_OVER);
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = View.MeasureSpec.getSize(widthMeasureSpec);
        int height = View.MeasureSpec.getSize(heightMeasureSpec);
        int size = height < dp(330) ? 0 : height < dp(430) ? 1 : height < dp(560) ? 2 : 3;
        int newWidth = Math.max(dp(160), Math.min(dp(560), width - dp(32)));
        if (layoutSize != size || contentWidth != newWidth) {
            layoutSize = size;
            contentWidth = newWidth;
            LayoutParams contentParams = (LayoutParams) content.getLayoutParams();
            contentParams.width = newWidth;
            content.setLayoutParams(contentParams);
            int[] logoHeights = {63, 90, 116, 144};
            LinearLayout.LayoutParams iconParams = (LinearLayout.LayoutParams) logo.getLayoutParams();
            iconParams.height = Math.min(dp(logoHeights[size]), Math.round(newWidth * 0.39f));
            logo.setLayoutParams(iconParams);
            int heading = size == 0 ? 17 : size == 1 ? 22 : size == 2 ? 27 : 32;
            title.setTextSize(heading);
            // Keep the spaced wordmark within narrow half-windows during docking.
            float length = title.getPaint().measureText(title.getText().toString());
            if (length > newWidth - dp(8)) {
                title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                        title.getTextSize() * (newWidth - dp(8)) / length);
            }
            subtitle.setTextSize(size == 0 ? 12 : size == 1 ? 14 : size == 2 ? 16 : 18);
            stage.setTextSize(size == 0 ? 13 : size == 1 ? 14 : size == 2 ? 16 : 17);
            topMargin(title, size < 2 ? 2 : 5);
            topMargin(subtitle, size < 2 ? 4 : 8);
            topMargin(stage, size == 0 ? 8 : size == 1 ? 14 : size == 2 ? 20 : 26);
            topMargin(rail, size < 2 ? 1 : 4);
            topMargin(cancel, size == 0 ? 6 : size == 1 ? 12 : size == 2 ? 17 : 20);
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        onAnimationFrame(System.nanoTime());
        scheduleAnimation();
    }

    @Override protected void onDetachedFromWindow() {
        attached = false;
        stopAnimation();
        super.onDetachedFromWindow();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        aggregatedVisible = visible;
        if (visible) scheduleAnimation(); else stopAnimation();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) scheduleAnimation(); else stopAnimation();
    }

    private boolean shouldAnimate() {
        return !destroyed && attached && aggregatedVisible && getWindowVisibility() == VISIBLE
                && isShown();
    }

    private void scheduleAnimation() {
        if (!callbackPosted && shouldAnimate()) {
            callbackPosted = true;
            Choreographer.getInstance().postFrameCallback(animation);
        }
    }

    private void stopAnimation() {
        if (callbackPosted) Choreographer.getInstance().removeFrameCallback(animation);
        callbackPosted = false;
        lastFrame = Long.MIN_VALUE;
    }

    // The local view and the service overlay share Android's monotonic frame clock.
    // Run at the display cadence when accelerated. Limit CPU repaint work on
    // software-only units, without rounding the phase during the handoff.
    void onAnimationFrame(long timeNanos) {
        if (destroyed || timeNanos == lastFrame) return;
        if (attached && !isHardwareAccelerated() && lastFrame != Long.MIN_VALUE
                && Math.floorDiv(timeNanos, SOFTWARE_FRAME_NANOS)
                == Math.floorDiv(lastFrame, SOFTWARE_FRAME_NANOS)) return;
        lastFrame = timeNanos;
        setAnimationPhase(Math.floorMod(timeNanos, CYCLE_NANOS) / (float) CYCLE_NANOS);
    }

    // Package-visible deterministic renderer/lifecycle hooks; not part of the app bridge.
    void setAnimationPhaseForTesting(float phase) { setAnimationPhase(phase); }
    boolean animationScheduledForTesting() { return callbackPosted; }
    Button cancelButtonForTesting() { return cancel; }

    private void setAnimationPhase(float phase) {
        animationPhase = phase - (float) Math.floor(phase);
        logo.invalidate();
        rail.invalidate();
    }

    private TextView label(String text, int color, int size) {
        TextView label = new TextView(getContext());
        label.setText(text);
        label.setTextColor(color);
        label.setTextSize(size);
        label.setGravity(Gravity.CENTER);
        label.setIncludeFontPadding(false);
        label.setFontFeatureSettings("kern");
        return label;
    }

    private LinearLayout.LayoutParams columnParams(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(top);
        return params;
    }

    private void topMargin(View view, int value) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) view.getLayoutParams();
        params.topMargin = dp(value);
        view.setLayoutParams(params);
    }

    private int dp(float value) { return Math.round(value * density); }

    /** Midnight lacquer. The edge stays opaque and dark under the system bars. */
    private static final class BackdropView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Shader sky = new RadialGradient(0, 0, 1,
                new int[]{0xff22364e, 0xff172638, 0xff0c1421, 0xff080c16},
                new float[]{0, .34f, .73f, 1}, Shader.TileMode.CLAMP);

        BackdropView(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.save();
            canvas.translate(getWidth() * .5f, getHeight() * .35f);
            canvas.scale(getWidth() * .50f, getHeight() * .44f);
            paint.setShader(sky);
            canvas.drawRect(-1, -1, 1, 1.5f, paint);
            canvas.restore();
        }
    }

    /** Aveo bowtie in a 640 × 200 coordinate space. Each chrome facet joins
     * the corresponding edge of the inset, including both oblique ends. */
    private final class LogoView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Path rim = profile(0), inset = profile(20), face = profile(24);
        private final Path[] bevel = new Path[12];
        private final Shader metal = new LinearGradient(0, 100, 640, 100,
                new int[]{0xff8493a3, 0xfffcffff, 0xffbbc7d0, 0xff6a7582, 0xfff9ffff,
                        0xffe6ebf0, 0xff8c9caa, 0xfff5f9ff, 0xffa3afbf},
                new float[]{0, .11f, .29f, .35f, .50f, .64f, .76f, .90f, 1},
                Shader.TileMode.CLAMP);
        private final Shader underside = new LinearGradient(20, 0, 610, 190,
                new int[]{0xff404a54, 0xff9caab4, 0xff313c4b, 0xff788799, 0xff303c4c,
                        0xffb5c5ce, 0xff3f4753}, null, Shader.TileMode.CLAMP);
        private final Shader sides = new LinearGradient(0, 0, 0, 200,
                new int[]{0xfff8fbff, 0xff566473, 0xffdce7ed, 0xfff4f9fa, 0xff7b8b99,
                        0xff354352, 0xffc7d7e3}, null, Shader.TileMode.CLAMP);
        private final Shader gold = new LinearGradient(0, 24, 0, 176,
                new int[]{0xffffdf7c, 0xffffc137, 0xfff3a213, 0xffcc7408, 0xfff4a617, 0xffffdd64},
                new float[]{0, .21f, .49f, .57f, .81f, 1}, Shader.TileMode.CLAMP);
        private final Shader ridge = new LinearGradient(0, 0, 640, 0,
                new int[]{0x40853504, 0x10fff8c6, 0x40ffed9f, 0x2d712d00, 0x21ffeca9, 0x33813600},
                new float[]{0, .22f, .499f, .501f, .77f, 1}, Shader.TileMode.CLAMP);
        private final Shader texture = mesh();
        private final Shader reflection = new LinearGradient(-125, 53, 125, 147,
                new int[]{0x00fff7d4, 0x31fff6dc, 0x80fffdf3, 0x24fff5dd, 0x00fffcf0},
                new float[]{0, .34f, .46f, .53f, 1}, Shader.TileMode.CLAMP);
        private final Shader bloom = new RadialGradient(0, 0, 1,
                new int[]{0x9fe5f5ff, 0x467cb7ee, 0x0071bafa},
                new float[]{0, .23f, 1}, Shader.TileMode.CLAMP);
        private final Shader gleam = new RadialGradient(0, 0, 1,
                new int[]{0xffffffff, 0xaaffffd1, 0x34ffc365, 0x00ff9a24},
                new float[]{0, .12f, .39f, 1}, Shader.TileMode.CLAMP);

        LogoView(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            float[] outer = vertices(0), inner = vertices(20);
            for (int i = 0; i < bevel.length; i++) {
                int a = 2 * i, b = (a + 2) % outer.length;
                Path facet = bevel[i] = new Path();
                facet.moveTo(outer[a], outer[a + 1]);
                facet.lineTo(outer[b], outer[b + 1]);
                facet.lineTo(inner[b], inner[b + 1]);
                facet.lineTo(inner[a], inner[a + 1]);
                facet.close();
            }
        }

        private float[] vertices(float depth) {
            float left = 220 + depth, right = 420 - depth;
            float top = 40 + depth, bottom = 160 - depth;
            // Inset parallel to the two 8:15 sloping ends.
            float near = depth * .6f, far = depth * 5 / 3;
            return new float[]{left, depth, right, depth, right, top, 640 - far, top,
                    576 - near, bottom, right, bottom, right, 200 - depth, left, 200 - depth,
                    left, bottom, far, bottom, 64 + near, top, left, top};
        }

        private Path profile(float depth) {
            float[] xy = vertices(depth);
            Path path = new Path();
            path.moveTo(xy[0], xy[1]);
            for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
            path.close();
            return path;
        }

        /** A tiny stationary embossing tile replaces thousands of individual highlights. */
        private Shader mesh() {
            Bitmap tile = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(tile);
            Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
            dot.setColor(0x40743200);
            canvas.drawCircle(2, 3, 1.5f, dot);
            canvas.drawCircle(6, 7, 1.5f, dot);
            dot.setColor(0x80fff6cc);
            canvas.drawCircle(2, 1, 1, dot);
            canvas.drawCircle(6, 5, 1, dot);
            return new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }

        private void light(Canvas canvas, Shader shader, float x, float y, float rx, float ry,
                           float intensity) {
            canvas.save();
            canvas.translate(x, y);
            canvas.scale(rx, ry);
            paint.setShader(shader);
            paint.setAlpha(Math.round(intensity * 255));
            canvas.drawCircle(0, 0, 1, paint);
            paint.setAlpha(255);
            canvas.restore();
        }

        @Override protected void onDraw(Canvas canvas) {
            float scale = Math.min(getWidth() / 704f, getHeight() / 276f);
            if (scale <= 0) return;
            canvas.save();
            canvas.translate(getWidth() * .5f, getHeight() * .5f);
            canvas.scale(scale, scale);
            canvas.translate(-320, -100);
            paint.reset();
            paint.setAntiAlias(true);
            paint.setDither(true);
            paint.setFilterBitmap(true);

            // Two tapered light trails behind the shoulders, fading before the view edge.
            float beamWidth = getWidth() / (2 * scale) - 30;
            light(canvas, bloom, 320, 100, beamWidth, 94, .42f);
            light(canvas, bloom, 320, 100, beamWidth, 3, .92f);
            paint.setShader(null);
            paint.setColor(0x77020710);
            canvas.save();
            canvas.translate(0, 8);
            canvas.drawPath(rim, paint);
            canvas.restore();
            paint.setAlpha(255);

            paint.setShader(metal);
            canvas.drawPath(rim, paint);
            for (int i = 0; i < bevel.length; i++) {
                if (i % 2 == 0 && (i < 4 || i == 10)) continue;
                paint.setShader(i % 2 == 0 ? underside : sides);
                canvas.drawPath(bevel[i], paint);
            }
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.7f);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(0xffe9f2f8);
            canvas.drawPath(rim, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xff50300f);
            canvas.drawPath(inset, paint);
            paint.setShader(gold);
            canvas.drawPath(face, paint);
            paint.setShader(ridge);
            canvas.drawPath(face, paint);
            paint.setShader(texture);
            canvas.drawPath(face, paint);
            paint.setShader(null);
            paint.setColor(0xffffdf79);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.4f);
            canvas.drawPath(face, paint);
            paint.setStyle(Paint.Style.FILL);

            // Sweep completely off the badge before wrapping. Only the light moves.
            float x = -200 + animationPhase * 1120;
            canvas.save();
            canvas.clipPath(rim);
            canvas.translate(x, 0);
            paint.setShader(reflection);
            canvas.drawRect(-200, 0, 200, 200, paint);
            canvas.restore();
            float shine = Math.max(0, 1 - Math.abs(x - 376) / 93);
            if (shine > 0) {
                light(canvas, gleam, x + 37, 1, 71, 4, shine);
                light(canvas, gleam, x + 37, 1, 19, 19, shine);
            }
            canvas.restore();
        }
    }

    private final class RailView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Shader glint = new RadialGradient(0, 0, 1,
                new int[]{0xffffe8b3, 0xffedb45b, 0x00e8943c}, null, Shader.TileMode.CLAMP);

        RailView(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.save();
            canvas.translate(getWidth() / 2f, getHeight() / 2f);
            float x = (float) Math.sin(animationPhase * Math.PI * 4);
            canvas.translate(x * getWidth() * .27f, 0);
            canvas.scale(getWidth() * .22f, Math.max(1f, density));
            paint.setShader(glint);
            canvas.drawCircle(0, 0, 1, paint);
            canvas.restore();
        }
    }
}
