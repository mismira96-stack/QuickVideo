package com.quickvideo.app;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.play.core.appupdate.AppUpdateInfo;
import com.google.android.play.core.appupdate.AppUpdateManager;
import com.google.android.play.core.appupdate.AppUpdateManagerFactory;
import com.google.android.play.core.appupdate.AppUpdateOptions;
import com.google.android.play.core.install.InstallStateUpdatedListener;
import com.google.android.play.core.install.model.AppUpdateType;

/** User-initiated update surface; never touches media, editing or saved app data. */
public final class AppInfoActivity extends ComponentActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AppUpdateManager manager;
    private AppUpdateInfo info;
    private TextView statusText, action, storeLink;
    private AppUpdateState.Status status = AppUpdateState.Status.CHECKING;
    private boolean querying, registered;
    private int request;
    private final AppUpdateInteraction interaction = new AppUpdateInteraction();
    private final ActivityResultLauncher<IntentSenderRequest> updateLauncher =
        registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
            // Google Play owns consent/download. Cancellation never loops the update prompt.
            info = null;
            interaction.consentResult(result.getResultCode() == RESULT_OK);
            if (result.getResultCode() == RESULT_OK) refresh();
            else render(AppUpdateState.Status.RETRY, getString(R.string.update_cancelled));
        });
    private final InstallStateUpdatedListener listener = state -> runOnUiThread(() -> {
        if (isFinishing() || isDestroyed()) return;
        interaction.installEvent();
        request++; querying = false; info = null;
        AppUpdateState.Status next = AppUpdateState.resolve(true, 0, state.installStatus(), false);
        String message = AppUpdateState.knownProgress(state.installStatus(), state.totalBytesToDownload())
            ? getString(R.string.update_progress, AppUpdateState.progress(state.bytesDownloaded(), state.totalBytesToDownload())) : null;
        render(next, message);
    });

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) interaction.restore(saved.getBoolean("updateConsentPending"), saved.getBoolean("updateCancelled"));
        buildUi();
        if (interaction.cancelled()) render(AppUpdateState.Status.RETRY, getString(R.string.update_cancelled));
        if (saved != null && !interaction.cancelled()) {
            String last = saved.getString("updateUiStatus", "");
            if (last.equals("DOWNLOADING")) render(AppUpdateState.Status.DOWNLOADING, null);
            if (last.equals("READY")) render(AppUpdateState.Status.READY, null);
        }
        manager = AppUpdateManagerFactory.create(this);
    }
    @Override protected void onStart() {
        super.onStart();
        if (production() && !registered) { manager.registerListener(listener); registered = true; }
    }
    @Override protected void onResume() {
        super.onResume();
        if (interaction.refreshOnResume()) refresh();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("updateConsentPending", interaction.consentPending());
        out.putBoolean("updateCancelled", interaction.cancelled());
        out.putString("updateUiStatus", status.name());
        super.onSaveInstanceState(out);
    }
    @Override protected void onStop() {
        if (registered) { manager.unregisterListener(listener); registered = false; }
        super.onStop();
    }
    @Override protected void onDestroy() {
        request++; handler.removeCallbacksAndMessages(null); super.onDestroy();
    }
    private boolean production() { return getPackageName().equals(AppUpdateBrand.STORE_PACKAGE); }
    private void refresh() {
        if (!production()) { render(AppUpdateState.Status.STORE_ONLY, getString(R.string.update_test_build)); return; }
        if (querying || status == AppUpdateState.Status.INSTALLING) return;
        querying = true; info = null; final int token = ++request;
        if (status != AppUpdateState.Status.DOWNLOADING && status != AppUpdateState.Status.READY)
            render(AppUpdateState.Status.CHECKING, null);
        handler.postDelayed(() -> {
            if (token == request && querying && !isDestroyed() && !isFinishing()) {
                request++; querying = false; render(AppUpdateState.Status.RETRY, null);
            }
        }, 20000);
        manager.getAppUpdateInfo().addOnSuccessListener(result -> {
            if (token != request || isDestroyed() || isFinishing()) return;
            querying = false; info = result;
            render(AppUpdateState.resolve(true, result.updateAvailability(), result.installStatus(),
                result.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)), null);
        }).addOnFailureListener(error -> {
            if (token != request || isDestroyed() || isFinishing()) return;
            querying = false; render(AppUpdateState.Status.RETRY, null);
        });
    }
    private void performAction() {
        if (status == AppUpdateState.Status.STORE_ONLY) { openStore(); return; }
        if (status == AppUpdateState.Status.READY) {
            request++; querying = false; info = null;
            render(AppUpdateState.Status.INSTALLING, null);
            manager.completeUpdate().addOnFailureListener(error -> {
                if (!isDestroyed() && !isFinishing()) render(AppUpdateState.Status.RETRY, null);
            });
            return;
        }
        if (status != AppUpdateState.Status.AVAILABLE || info == null) { interaction.explicitRetry(); refresh(); return; }
        AppUpdateInfo current = info; info = null;
        interaction.beginConsent();
        render(AppUpdateState.Status.CHECKING, null);
        try {
            boolean started = manager.startUpdateFlowForResult(current, updateLauncher,
                AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build());
            if (!started) { interaction.flowFailed(); render(AppUpdateState.Status.STORE_ONLY, null); }
        } catch (Exception unavailable) { interaction.flowFailed(); render(AppUpdateState.Status.RETRY, null); }
    }
    private void render(AppUpdateState.Status value, String message) {
        status = value;
        int label = R.string.update_check, detail = R.string.update_checking;
        boolean enabled = true;
        switch (value) {
            case CHECKING: enabled = false; break;
            case CURRENT: detail = R.string.update_current; break;
            case AVAILABLE: label = R.string.update_start; detail = R.string.update_available; break;
            case DOWNLOADING: label = R.string.update_downloading; detail = R.string.update_background; enabled = false; break;
            case READY: label = R.string.update_restart; detail = R.string.update_ready; break;
            case INSTALLING: label = R.string.update_installing; detail = R.string.update_installing; enabled = false; break;
            case STORE_ONLY: detail = R.string.update_store_only; enabled = false; break;
            case RETRY: detail = R.string.update_failed; break;
        }
        statusText.setText(message == null ? getString(detail) : message);
        action.setText(label); action.setEnabled(enabled); action.setAlpha(enabled ? 1f : .55f);
        boolean emphasized = value == AppUpdateState.Status.AVAILABLE || value == AppUpdateState.Status.READY;
        GradientDrawable actionBackground = shape(emphasized ? AppUpdateBrand.ACCENT : android.graphics.Color.TRANSPARENT, 14);
        if (!emphasized) actionBackground.setStroke(dp(1), (AppUpdateBrand.SECONDARY & 0x00ffffff) | 0x55000000);
        action.setBackground(actionBackground);
        action.setTextColor(emphasized ? 0xffffffff : AppUpdateBrand.SECONDARY);
        storeLink.setVisibility(View.VISIBLE);
    }
    private void openStore() {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + AppUpdateBrand.STORE_PACKAGE))
            .setPackage("com.android.vending")); }
        catch (Exception unavailable) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + AppUpdateBrand.STORE_PACKAGE))); }
            catch (Exception noBrowser) { Toast.makeText(this, R.string.update_store_failed, Toast.LENGTH_SHORT).show(); }
        }
    }
    private void buildUi() {
        getWindow().setStatusBarColor(AppUpdateBrand.BACKGROUND);
        getWindow().setNavigationBarColor(AppUpdateBrand.BACKGROUND);
        boolean light = android.graphics.Color.luminance(AppUpdateBrand.BACKGROUND) > .5f;
        getWindow().getDecorView().setSystemUiVisibility(light ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(AppUpdateBrand.BACKGROUND);
        LinearLayout body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(12), dp(20), dp(24)); scroll.addView(body);
        ViewCompat.setOnApplyWindowInsetsListener(scroll, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });
        LinearLayout header = new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text("‹", 32, AppUpdateBrand.TEXT); back.setGravity(Gravity.CENTER);
        back.setContentDescription(getString(R.string.update_back)); back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        header.addView(text(getString(R.string.update_info), 20, AppUpdateBrand.TEXT)); body.addView(header);
        TextView name = text(getString(R.string.app_name), 27, AppUpdateBrand.TEXT); name.setTypeface(null, Typeface.BOLD);
        name.setPadding(0, dp(28), 0, dp(8)); body.addView(name);
        TextView version = text(getString(R.string.update_version, AppInfoEntry.version(this)), 14, AppUpdateBrand.SECONDARY);
        body.addView(version);
        LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(20), dp(20), dp(20)); card.setBackground(shape(AppUpdateBrand.SURFACE, 20));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2); cp.topMargin = dp(28); body.addView(card, cp);
        statusText = text(getString(R.string.update_checking), 15, AppUpdateBrand.TEXT);
        statusText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE); card.addView(statusText);
        action = button(getString(R.string.update_check), false); action.setOnClickListener(v -> performAction());
        LinearLayout actions = new LinearLayout(this);
        boolean stacked = getResources().getConfiguration().screenWidthDp < 360 || getResources().getConfiguration().fontScale > 1.2f;
        actions.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2); rowParams.topMargin = dp(20); card.addView(actions, rowParams);
        LinearLayout.LayoutParams ap = stacked ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1f);
        actions.addView(action, ap);
        storeLink = button(getString(R.string.update_store_short), false); storeLink.setOnClickListener(v -> openStore());
        GradientDrawable storeBackground = shape(android.graphics.Color.TRANSPARENT, 14);
        storeBackground.setStroke(dp(1), (AppUpdateBrand.SECONDARY & 0x00ffffff) | 0x55000000); storeLink.setBackground(storeBackground);
        LinearLayout.LayoutParams sp = stacked ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1f);
        if (stacked) sp.topMargin = dp(10); else sp.leftMargin = dp(10); actions.addView(storeLink, sp);
        int privacy = getResources().getIdentifier("privacy_policy_url", "string", getPackageName());
        if (privacy != 0) {
            int disclosure = getResources().getIdentifier("privacy_policy_disclosure", "string", getPackageName());
            if (disclosure != 0) {
                TextView notice = text(getString(disclosure), 13, AppUpdateBrand.SECONDARY);
                notice.setPadding(0, dp(24), 0, dp(8)); body.addView(notice);
            }
            TextView policy = button(getString(R.string.update_privacy), false);
            policy.setOnClickListener(v -> { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(privacy)))); }
                catch (Exception error) { Toast.makeText(this, R.string.update_link_failed, Toast.LENGTH_SHORT).show(); } });
            body.addView(policy);
        }
        setContentView(scroll); ViewCompat.requestApplyInsets(scroll);
    }
    private TextView text(String value, int size, int color) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(color);
        t.setFontFeatureSettings("kern"); return t;
    }
    private TextView button(String value, boolean primary) {
        TextView t = text(value, 15, primary ? 0xffFFFFFF : AppUpdateBrand.SECONDARY);
        t.setGravity(Gravity.CENTER); t.setMinHeight(dp(52)); t.setPadding(dp(12), dp(12), dp(12), dp(12));
        if (primary) t.setBackground(shape(AppUpdateBrand.ACCENT, 14));
        t.setClickable(true); t.setFocusable(true); return t;
    }
    private GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
}
