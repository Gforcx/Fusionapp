package fr.roaddeck.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import java.util.function.Consumer;
import org.json.JSONObject;

/** The native frame, bars and spectrum share the dashboard's seven RGB colours.
 * Their background always stays dark and opaque, including for a light theme. */
final class OverlayPalette {
    static final OverlayPalette ORIGINAL = new OverlayPalette();
    final int background, mapEdge, panelEdge, previewFill, previewInk;
    final int network, networkText, emptyColumn;
    final int[] spectrum;

    private OverlayPalette() {
        background = 0xff0c1020;
        mapEdge = 0xff986acc;
        panelEdge = 0xff34263f;
        previewFill = 0xffab47e5;
        previewInk = 0xffffffff;
        network = 0xff9ecafa;
        networkText = 0xffd5ddf3;
        emptyColumn = 0xff515b78;
        spectrum = new int[]{0xffa384ff, 0xffd69df8, 0xff98aaff, 0xff68e4ed};
    }

    private OverlayPalette(int accent, int accent2, int base, int surface,
                           int ink, int muted, int onAccent) {
        background = dark(base);
        mapEdge = readable(accent, background, 3f);
        panelEdge = mix(dark(surface), mapEdge, .18f);
        previewFill = accent;
        previewInk = readable(onAccent, accent, 4.5f);
        network = readable(accent2, background, 3f);
        networkText = readable(ink, background, 4.5f);
        emptyColumn = mix(background, readable(muted, background, 3f), .38f);
        spectrum = new int[]{mapEdge, mix(mapEdge, networkText, .31f),
                mix(network, mapEdge, .29f), network};
    }

    static OverlayPalette read(Context context) {
        JSONObject p = new Config(context).read().optJSONObject("palette");
        if (p == null) return ORIGINAL;
        try {
            return new OverlayPalette(rgb(p,"accent"), rgb(p,"accent2"), rgb(p,"base"),
                    rgb(p,"surface"), rgb(p,"ink"), rgb(p,"muted"), rgb(p,"onAccent"));
        } catch (IllegalArgumentException malformed) {
            // Do not mix products of a partially saved theme with the original.
            return ORIGINAL;
        }
    }

    private static int rgb(JSONObject palette, String key) {
        String value = palette.optString(key, "");
        if (value.length() != 7 || value.charAt(0) != '#') throw new IllegalArgumentException();
        for (int i = 1; i < 7; i++)
            if (Character.digit(value.charAt(i), 16) < 0) throw new IllegalArgumentException();
        return Color.parseColor(value);
    }

    private static int mix(int a, int b, float weight) {
        return Color.rgb(Math.round(Color.red(a) * (1-weight) + Color.red(b) * weight),
                Math.round(Color.green(a) * (1-weight) + Color.green(b) * weight),
                Math.round(Color.blue(a) * (1-weight) + Color.blue(b) * weight));
    }

    private static int dark(int base) {
        int peak = Math.max(Color.red(base), Math.max(Color.green(base), Color.blue(base)));
        return peak <= 56 ? base : mix(Color.BLACK, base, 56f / peak);
    }

    private static int readable(int ink, int back, float required) {
        float a = Color.luminance(ink) + .05f, b = Color.luminance(back) + .05f;
        if (Math.max(a, b) >= required * Math.min(a, b)) return ink;
        int target = b > .229f ? Color.BLACK : Color.WHITE;
        for (int i = 1; i < 10; i++) {
            int brighter = mix(ink, target, i / 10f);
            float adjusted = Color.luminance(brighter) + .05f;
            if (Math.max(adjusted, b) >= required * Math.min(adjusted, b)) return brighter;
        }
        return target;
    }

    /** Subscribe only while attached. No preference access on the frame clock. */
    static final class Watch implements SharedPreferences.OnSharedPreferenceChangeListener {
        private final Context context;
        private final SharedPreferences preferences;
        private final Consumer<OverlayPalette> receiver;
        Watch(Context context, Consumer<OverlayPalette> receiver) {
            this.context = context;
            this.receiver = receiver;
            preferences = context.getSharedPreferences("roaddeck", Context.MODE_PRIVATE);
        }
        void start() {
            preferences.registerOnSharedPreferenceChangeListener(this);
            receiver.accept(read(context));
        }
        void stop() { preferences.unregisterOnSharedPreferenceChangeListener(this); }
        @Override public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
            if (key == null || "settings".equals(key)) receiver.accept(read(context));
        }
    }
}
