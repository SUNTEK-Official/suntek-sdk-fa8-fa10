package com.suntek.face.demo;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shared base for lightweight SDK demonstration panels: provides a pinned output card,
 * scrollable body container, off-UI-thread execution on a single shared daemon pool,
 * and lifecycle-safe UI updates.
 */
abstract class SdkPanelBase {
    /**
     * Shared serialized background I/O pool across lightweight SDK panels so the Demo
     * keeps minimal idle threads while keeping all Binder IPC off the UI thread.
     */
    static final ExecutorService SHARED_IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "DemoSharedSdkIo");
        t.setDaemon(true);
        return t;
    });

    interface ThrowingTask {
        void run() throws Exception;
    }

    final Activity activity;
    final LinearLayout rootView;
    final TextView outView;
    final LinearLayout body;
    volatile boolean destroyed = false;

    SdkPanelBase(Activity activity, String pinnedTitle, String readyText) {
        this.activity = activity;

        rootView = new LinearLayout(activity);
        rootView.setOrientation(LinearLayout.VERTICAL);

        UiKit.PinnedOutputCard pinnedOut = UiKit.makePinnedOutputCard(
                activity,
                pinnedTitle,
                DemoI18n.t("清空", "Clear"),
                v -> setOutput(readyText));
        outView = pinnedOut.outputView;
        outView.setText(readyText);
        rootView.addView(pinnedOut.root);

        ScrollView scrollRoot = new ScrollView(activity);
        scrollRoot.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));
        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scrollRoot.addView(body);
        rootView.addView(scrollRoot);
    }

    final View getView() {
        return rootView;
    }

    void onDestroy() {
        destroyed = true;
    }

    final void runBg(final ThrowingTask task) {
        if (destroyed) {
            return;
        }
        try {
            SHARED_IO.execute(() -> {
                if (destroyed) {
                    return;
                }
                try {
                    task.run();
                } catch (Throwable th) {
                    setOutput(DemoI18n.t("❌ 异常: ", "❌ Error: ") + th.getMessage());
                }
            });
        } catch (RuntimeException ignored) {
        }
    }

    final void postUi(final Runnable action) {
        if (destroyed) {
            return;
        }
        activity.runOnUiThread(() -> {
            if (!destroyed) {
                action.run();
            }
        });
    }

    final void setOutput(final String text) {
        postUi(() -> outView.setText(text));
    }
}
