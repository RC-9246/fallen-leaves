package io.github.rootleaf.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.DialogFragment;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import org.json.JSONException;
import org.json.JSONObject;

/** Built-in, resource-only themes. The preference is private to each installed application. */
public final class ThemePack {
    public enum Design {
        NATIVE("native", "原生概览"), JOURNAL("journal", "自然手记"), INSTRUMENT("instrument", "专业仪表"),
        HEALTH("health", "健康摘要"), SETTINGS("settings", "分组设置"), STOCKS("stocks", "股市式趋势"),
        RETURN_DIGEST("return-digest", "切回摘要 · iOS 15");
        public final String id, label;
        Design(String id, String label) { this.id = id; this.label = label; }
        public static Design from(Object id) {
            if (id == null) return RETURN_DIGEST;
            for (Design design : values()) if (design.id.equals(id)) return design;
            return NATIVE;
        }
    }

    public interface Host { android.view.View onInterfaceThemeChanged(); }
    private static final ThemePack[][] CACHE = new ThemePack[Design.values().length][4];
    private static final String STORE = "interface_themes", KEY = "selected_pack", DIALOG = "interface_theme_picker";
    public final Design design;
    public final int page, surface, ink, muted, rule, accent, soft, radius, titleSize;
    public final Typeface titleFace;

    public static Design selected(Context context) {
        return Design.from(context.getSharedPreferences(STORE, 0).getAll().get(KEY));
    }
    public static final String APPEARANCE_CHANGED = "io.github.rootleaf.ui.action.APPEARANCE_CHANGED";

    public static void notifyAppearanceChanged(Context context) {
        context.sendBroadcast(new Intent(APPEARANCE_CHANGED).setPackage(context.getPackageName()));
    }

    public static boolean save(Context context, Design next) {
        Design previous = selected(context);
        if (next == previous) return false;
        SharedPreferences store = context.getSharedPreferences(STORE, 0);
        // A user can force-stop immediately after the new layout appears.
        if (store.edit().putString(KEY, next.id).commit()) {
            notifyAppearanceChanged(context);
            return true;
        }
        store.edit().putString(KEY, previous.id).apply();
        Toast.makeText(context, "主题保存失败，请检查存储空间后重试", Toast.LENGTH_LONG).show();
        return false;
    }
    public static String[] labels() {
        Design[] designs = Design.values();
        String[] labels = new String[designs.length];
        for (int i = 0; i < labels.length; i++) labels[i] = designs[i].label;
        return labels;
    }
    private ThemePack(Design design, JSONObject spec, boolean night, boolean battery) throws JSONException {
        this.design = design;
        if (!design.id.equals(spec.getString("id")) || !design.label.equals(spec.getString("name")))
            throw new JSONException("Theme identity mismatch");
        radius = spec.getInt("radius");
        titleSize = spec.getInt("titleSize");
        titleFace = Typeface.create(spec.getString("font"), Typeface.BOLD);
        JSONObject colors = spec.getJSONObject(night ? "night" : "day");
        page = Color.parseColor(colors.getString("page"));
        surface = Color.parseColor(colors.getString("surface"));
        ink = Color.parseColor(colors.getString("ink"));
        muted = Color.parseColor(colors.getString("muted"));
        rule = Color.parseColor(colors.getString("rule"));
        accent = Color.parseColor(colors.getString(battery ? "rootAccent" : "leafAccent"));
        soft = Color.parseColor(colors.getString(battery ? "rootSoft" : "leafSoft"));
    }
    private ThemePack(boolean night) {
        design = Design.NATIVE;
        radius = 18; titleSize = 26; titleFace = Typeface.DEFAULT_BOLD;
        page = night ? 0xff151a17 : 0xfff4f6f4;
        surface = night ? 0xff252926 : Color.WHITE;
        ink = night ? 0xffedf3ef : 0xff193227;
        muted = night ? 0xffb1c2b4 : 0xff4d6153;
        rule = night ? 0xff48544b : 0xffd4e0d6;
        accent = night ? 0xffaadabe : 0xff206547;
        soft = night ? 0xff304336 : 0xffe4f1e7;
    }
    public static synchronized ThemePack load(Context context, boolean battery) {
        boolean night = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        Design design = selected(context);
        int variant = (night ? 2 : 0) + (battery ? 1 : 0);
        ThemePack[] variants = CACHE[design.ordinal()];
        if (variants[variant] != null) return variants[variant];
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                context.getAssets().open("interface-themes/" + design.id + ".json"), "UTF-8"))) {
            StringBuilder json = new StringBuilder();
            for (String line; (line = reader.readLine()) != null;) json.append(line);
            variants[variant] = new ThemePack(design, new JSONObject(json.toString()), night, battery);
            return variants[variant];
        } catch (IOException | JSONException | IllegalArgumentException ex) {
            android.util.Log.w("InterfaceTheme", "Using the built-in fallback for " + design.id, ex);
            return new ThemePack(night);
        }
    }
    public GradientDrawable shape(Context context, int color, boolean outline) {
        float density = context.getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(radius * density);
        if (outline) bg.setStroke(Math.max(1, Math.round(density)), rule);
        return bg;
    }
    public static void choose(Activity activity) {
        if (activity.getFragmentManager().findFragmentByTag(DIALOG) == null)
            new Picker().show(activity.getFragmentManager(), DIALOG);
    }
    // Change the view hierarchy after the picker releases its window and accessibility focus.
    public static void applyAfterDialog(Activity activity) {
        activity.getWindow().getDecorView().post(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (activity instanceof Host) {
                android.view.View changed = ((Host) activity).onInterfaceThemeChanged();
                UiMotion.enter(changed, 0);
                activity.getWindow().getDecorView().sendAccessibilityEvent(
                        android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
            } else activity.recreate();
        });
    }
    public static final class Picker extends DialogFragment {
        @Override public Dialog onCreateDialog(Bundle state) {
            Activity activity = getActivity();
            return new AlertDialog.Builder(activity).setTitle("界面主题包")
                    .setSingleChoiceItems(labels(), selected(activity).ordinal(), (dialog, index) -> {
                        boolean changed = save(activity, Design.values()[index]);
                        dismiss();
                        if (changed) applyAfterDialog(activity);
                    }).setNegativeButton("取消", null).create();
        }
    }
}
