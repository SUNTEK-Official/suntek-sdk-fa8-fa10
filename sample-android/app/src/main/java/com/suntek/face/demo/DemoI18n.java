package com.suntek.face.demo;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Lightweight runtime bilingual (Chinese / English) helper for the Demo app.
 * Uses Android SharedPreferences ("face_demo_prefs", key "lang") and supports
 * intent override (--es lang en|zh) for automated testing. Defaults to English when unset.
 */
public final class DemoI18n {
    public static final String PREFS_NAME = "face_demo_prefs";
    public static final String KEY_LANG = "lang";
    public static final String LANG_EN = "en";
    public static final String LANG_ZH = "zh";

    private static volatile String currentLang = LANG_EN;

    private DemoI18n() {}

    public static void init(Context context, String intentLang) {
        if (context == null) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (LANG_EN.equalsIgnoreCase(intentLang) || LANG_ZH.equalsIgnoreCase(intentLang)) {
            currentLang = LANG_ZH.equalsIgnoreCase(intentLang) ? LANG_ZH : LANG_EN;
            prefs.edit().putString(KEY_LANG, currentLang).apply();
            return;
        }
        String saved = prefs.getString(KEY_LANG, null);
        if (LANG_EN.equals(saved) || LANG_ZH.equals(saved)) {
            currentLang = saved;
            return;
        }
        currentLang = LANG_EN;
    }

    public static String toggle(Context context) {
        currentLang = isZh() ? LANG_EN : LANG_ZH;
        if (context != null) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LANG, currentLang)
                    .apply();
        }
        return currentLang;
    }

    public static boolean isZh() {
        return LANG_ZH.equals(currentLang);
    }

    public static String lang() {
        return currentLang;
    }

    public static String t(String zh, String en) {
        return isZh() ? zh : en;
    }
}
