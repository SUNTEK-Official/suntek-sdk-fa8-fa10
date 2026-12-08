package com.suntek.face.demo;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCharacteristics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.suntek.face.sdk.LightType;
import com.suntek.face.sdk.SuntekFaceDevice;

import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared light-mode UI helper components for the SUNTEK Face Terminal SDK reference Demo.
 */
final class UiKit {
    static final int BG_PAGE = Color.parseColor("#F4F6F9");
    static final int BG_HEADER = Color.parseColor("#FFFFFF");
    static final int BG_CARD = Color.parseColor("#FFFFFF");
    static final int BG_INPUT = Color.parseColor("#F8FAFC");
    static final int BG_LOG = Color.parseColor("#F8FAFC");

    static final int BORDER_SUBTLE = Color.parseColor("#E2E8F0");
    static final int BORDER_INPUT = Color.parseColor("#CBD5E1");
    static final int BORDER_OUTPUT = Color.parseColor("#BFDBFE");

    static final int TEXT_PRIMARY = Color.parseColor("#0F172A");
    static final int TEXT_SECONDARY = Color.parseColor("#475569");
    static final int TEXT_MUTED = Color.parseColor("#64748B");
    static final int TEXT_MONO = Color.parseColor("#1E293B");
    static final int TEXT_OUTPUT_TITLE = Color.parseColor("#1D4ED8");

    static final int ACCENT_BLUE = Color.parseColor("#2563EB");
    static final int ACCENT_TEAL = Color.parseColor("#0D9488");
    static final int ACCENT_GREEN = Color.parseColor("#16A34A");
    static final int ACCENT_AMBER = Color.parseColor("#D97706");
    static final int BTN_DANGER = Color.parseColor("#DC2626");
    static final int BTN_NEUTRAL = Color.parseColor("#F1F5F9");

    static final int CHIP_GREEN_BG = Color.parseColor("#DCFCE7");
    static final int CHIP_GREEN_FG = Color.parseColor("#15803D");
    static final int CHIP_RED_BG = Color.parseColor("#FEE2E2");
    static final int CHIP_RED_FG = Color.parseColor("#B91C1C");
    static final int CHIP_AMBER_BG = Color.parseColor("#FEF3C7");
    static final int CHIP_AMBER_FG = Color.parseColor("#B45309");
    static final int CHIP_NEUTRAL_BG = Color.parseColor("#E2E8F0");
    static final int CHIP_NEUTRAL_FG = Color.parseColor("#475569");
    static final int CHIP_BLUE_BG = Color.parseColor("#DBEAFE");
    static final int CHIP_BLUE_FG = Color.parseColor("#1D4ED8");

    static final class PinnedOutputCard {
        final LinearLayout root;
        final TextView titleView;
        final TextView outputView;
        final Button clearButton;

        PinnedOutputCard(LinearLayout root, TextView titleView, TextView outputView, Button clearButton) {
            this.root = root;
            this.titleView = titleView;
            this.outputView = outputView;
            this.clearButton = clearButton;
        }
    }

    private UiKit() {
    }

    static int dp(Context ctx, int value) {
        if (ctx == null || ctx.getResources() == null) {
            return value;
        }
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable makeRoundRect(Context ctx, int fillColor, int cornerDp, int strokeColor, int strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(ctx, cornerDp));
        if (strokeDp > 0) {
            gd.setStroke(dp(ctx, strokeDp), strokeColor);
        }
        return gd;
    }

    static void setButtonBg(Button button, int bgColor) {
        if (button == null) return;
        Context ctx = button.getContext();
        if (bgColor == BTN_NEUTRAL || bgColor == BG_INPUT || bgColor == BG_CARD || bgColor == BG_PAGE) {
            button.setBackground(makeRoundRect(ctx, bgColor, 8, BORDER_INPUT, 1));
            button.setTextColor(TEXT_PRIMARY);
        } else {
            button.setBackground(makeRoundRect(ctx, bgColor, 8, 0, 0));
            button.setTextColor(Color.WHITE);
        }
    }

    static Button makeTabButton(Context ctx, String text) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        int hPad = dp(ctx, 6);
        int vPad = dp(ctx, 6);
        b.setPadding(hPad, vPad, hPad, vPad);
        int minH = dp(ctx, 36);
        b.setMinHeight(minH);
        b.setMinimumHeight(minH);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        int m = dp(ctx, 3);
        lp.leftMargin = m;
        lp.rightMargin = m;
        b.setLayoutParams(lp);
        setTabButtonActive(b, false);
        return b;
    }

    static void setTabButtonActive(Button b, boolean active) {
        if (b == null) return;
        Context ctx = b.getContext();
        if (active) {
            b.setBackground(makeRoundRect(ctx, ACCENT_BLUE, 8, 0, 0));
            b.setTextColor(Color.WHITE);
        } else {
            b.setBackground(makeRoundRect(ctx, BG_PAGE, 8, BORDER_SUBTLE, 1));
            b.setTextColor(TEXT_SECONDARY);
        }
    }

    static LinearLayout makeCard(Context ctx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeRoundRect(ctx, BG_CARD, 10, BORDER_SUBTLE, 1));
        int hPad = dp(ctx, 14);
        int vPad = dp(ctx, 12);
        card.setPadding(hPad, vPad, hPad, vPad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 10);
        card.setLayoutParams(lp);
        return card;
    }

    static LinearLayout makeRow(Context ctx) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 6);
        row.setLayoutParams(lp);
        return row;
    }

    static TextView makeSectionTitle(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(TEXT_PRIMARY);
        tv.setTextSize(14f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 4);
        tv.setLayoutParams(lp);
        return tv;
    }

    static LinearLayout makeSectionHeader(Context ctx, String title, String description) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 6);
        box.setLayoutParams(lp);

        box.addView(makeSectionTitle(ctx, title));

        if (description != null && !description.isEmpty()) {
            TextView descView = new TextView(ctx);
            descView.setText(description);
            descView.setTextColor(TEXT_SECONDARY);
            descView.setTextSize(12f);
            descView.setLineSpacing(dp(ctx, 2), 1.05f);
            box.addView(descView);
        }
        return box;
    }

    static TextView makeInfoText(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(TEXT_SECONDARY);
        tv.setTextSize(12f);
        tv.setLineSpacing(dp(ctx, 2), 1.05f);
        return tv;
    }

    static TextView makeGroupLabel(Context ctx, String text) {
        TextView tv = makeInfoText(ctx, text);
        tv.setTextSize(11.5f);
        tv.setTextColor(TEXT_MUTED);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 8);
        tv.setLayoutParams(lp);
        return tv;
    }

    static CheckBox makeCheckBox(Context ctx, String label, boolean checked) {
        CheckBox cb = new CheckBox(ctx);
        cb.setText(label);
        cb.setChecked(checked);
        cb.setTextColor(TEXT_PRIMARY);
        cb.setTextSize(12f);
        cb.setMinHeight(dp(ctx, 40));
        cb.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return cb;
    }

    static TextView makeStatusChip(Context ctx, String text, int bgColor, int textColor) {
        TextView chip = new TextView(ctx);
        chip.setText(text);
        chip.setTextColor(textColor);
        chip.setTextSize(11.5f);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        chip.setBackground(makeRoundRect(ctx, bgColor, 20, 0, 0));
        return chip;
    }

    static void updateStatusChip(TextView chip, String text, int bgColor, int textColor) {
        if (chip == null) return;
        chip.setText(text);
        chip.setTextColor(textColor);
        chip.setBackground(makeRoundRect(chip.getContext(), bgColor, 20, 0, 0));
    }

    static void addChipsToRow(Context ctx, LinearLayout row, TextView... chips) {
        int gap = dp(ctx, 6);
        for (int i = 0; i < chips.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i + 1 < chips.length) {
                lp.rightMargin = gap;
            }
            chips[i].setLayoutParams(lp);
            row.addView(chips[i]);
        }
    }

    static Button makeButton(Context ctx, String text, int bgColor, float weight) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12.5f);
        b.setGravity(Gravity.CENTER);
        b.setMaxLines(2);
        setButtonBg(b, bgColor);
        int hPad = dp(ctx, 10);
        int vPad = dp(ctx, 8);
        b.setPadding(hPad, vPad, hPad, vPad);
        int minH = dp(ctx, 44);
        b.setMinHeight(minH);
        b.setMinimumHeight(minH);
        LinearLayout.LayoutParams lp = weight > 0f
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int margin = dp(ctx, 4);
        lp.leftMargin = margin;
        lp.rightMargin = margin;
        b.setLayoutParams(lp);
        return b;
    }

    static Spinner makeStyledSpinner(final Context ctx, String[] items) {
        Spinner spinner = new Spinner(ctx);
        spinner.setBackground(makeRoundRect(ctx, BG_INPUT, 8, BORDER_INPUT, 1));
        spinner.setMinimumHeight(dp(ctx, 44));
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                ctx, android.R.layout.simple_spinner_item, items) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(TEXT_PRIMARY);
                tv.setTextSize(13f);
                tv.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8));
                tv.setMinHeight(dp(ctx, 44));
                tv.setGravity(Gravity.CENTER_VERTICAL);
                return tv;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                tv.setBackgroundColor(Color.WHITE);
                tv.setTextColor(TEXT_PRIMARY);
                tv.setTextSize(13f);
                tv.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
                tv.setMinHeight(dp(ctx, 44));
                tv.setGravity(Gravity.CENTER_VERTICAL);
                return tv;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        return spinner;
    }

    static EditText makeEditText(Context ctx, String hint, String initialText) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        if (initialText != null) {
            et.setText(initialText);
        }
        et.setTextColor(TEXT_PRIMARY);
        et.setHintTextColor(TEXT_MUTED);
        et.setTextSize(13f);
        et.setSingleLine(true);
        et.setBackground(makeRoundRect(ctx, BG_INPUT, 8, BORDER_INPUT, 1));
        et.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
        et.setMinHeight(dp(ctx, 44));
        return et;
    }

    static void setWeightedView(View v, float weight, int leftMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        if (leftMarginDp > 0) {
            lp.leftMargin = dp(v.getContext(), leftMarginDp);
        }
        v.setLayoutParams(lp);
    }

    static PinnedOutputCard makePinnedOutputCard(
            Context ctx, String title, String clearText, View.OnClickListener onClear) {
        return makePinnedOutputCard(ctx, title, clearText, 84, onClear);
    }

    static PinnedOutputCard makePinnedOutputCard(
            Context ctx, String title, String clearText, int scrollHeightDp, View.OnClickListener onClear) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeRoundRect(ctx, BG_LOG, 10, BORDER_OUTPUT, 1));
        int pad = dp(ctx, 10);
        card.setPadding(pad, dp(ctx, 8), pad, dp(ctx, 8));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(ctx, 8);
        card.setLayoutParams(cardLp);

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView titleView = new TextView(ctx);
        titleView.setText(title);
        titleView.setTextColor(TEXT_OUTPUT_TITLE);
        titleView.setTextSize(12.5f);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(titleView);

        Button clearBtn = new Button(ctx);
        clearBtn.setText(clearText);
        clearBtn.setAllCaps(false);
        clearBtn.setTextSize(11.5f);
        setButtonBg(clearBtn, BTN_NEUTRAL);
        clearBtn.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        clearBtn.setMinHeight(dp(ctx, 36));
        clearBtn.setMinimumHeight(dp(ctx, 36));
        if (onClear != null) {
            clearBtn.setOnClickListener(onClear);
        }
        header.addView(clearBtn);
        card.addView(header);

        ScrollView outScroll = new ScrollView(ctx);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, scrollHeightDp));
        scrollLp.topMargin = dp(ctx, 6);
        outScroll.setLayoutParams(scrollLp);

        TextView outTv = new TextView(ctx);
        outTv.setTypeface(Typeface.MONOSPACE);
        outTv.setTextColor(TEXT_MONO);
        outTv.setTextSize(11.5f);
        outTv.setTextIsSelectable(true);
        outScroll.addView(outTv);
        card.addView(outScroll);

        return new PinnedOutputCard(card, titleView, outTv, clearBtn);
    }

    /**
     * Shared coalesced SeekBar factory for LED fill-light brightness controls (prevents Binder flooding).
     */
    static SeekBar makeCoalescedLightBar(
            final Activity activity,
            final LightType light,
            final TextView label,
            final String prefix,
            final AtomicInteger pendingSlot,
            final ExecutorService executor,
            final Runnable onErrorOrDone) {
        SeekBar bar = new SeekBar(activity);
        bar.setMax(255);
        bar.setPadding(dp(activity, 6), dp(activity, 6), dp(activity, 6), dp(activity, 10));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                label.setText(prefix + progress);
                if (fromUser) {
                    dispatchCoalescedLight(light, progress, pendingSlot, executor, onErrorOrDone);
                }
            }

            @Override public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                dispatchCoalescedLight(light, seekBar.getProgress(), pendingSlot, executor, onErrorOrDone);
            }
        });
        return bar;
    }

    static void dispatchCoalescedLight(
            final LightType light,
            final int brightness,
            final AtomicInteger pendingSlot,
            final ExecutorService executor,
            final Runnable onAfter) {
        pendingSlot.set(brightness);
        try {
            executor.execute(() -> {
                int target = pendingSlot.getAndSet(-1);
                if (target < 0) return;
                try {
                    SuntekFaceDevice.getInstance().setLightBrightness(light, target);
                    if (onAfter != null) onAfter.run();
                } catch (Throwable ignored) {
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    static TextView createMonospaceLogView(Context ctx, ScrollView parentScroll) {
        parentScroll.setBackground(makeRoundRect(ctx, BG_CARD, 10, BORDER_SUBTLE, 1));
        TextView tv = new TextView(ctx);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(TEXT_MONO);
        tv.setTextSize(11.5f);
        int hPad = dp(ctx, 12);
        int vPad = dp(ctx, 10);
        tv.setPadding(hPad, vPad, hPad, vPad);
        tv.setTextIsSelectable(true);
        parentScroll.addView(tv);
        return tv;
    }

    static String cameraFacingLabel(Integer facing) {
        if (facing == null) {
            return DemoI18n.t("未知", "UNKNOWN");
        }
        if (facing == CameraCharacteristics.LENS_FACING_BACK) {
            return DemoI18n.t("后置", "BACK");
        }
        if (facing == CameraCharacteristics.LENS_FACING_EXTERNAL) {
            return DemoI18n.t("外接", "EXTERNAL");
        }
        return DemoI18n.t("前置", "FRONT");
    }

    static String readSystemProperty(String key, String fallback) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            Object v = get.invoke(null, key, fallback);
            return v instanceof String ? (String) v : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }
}
