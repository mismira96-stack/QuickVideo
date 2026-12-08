package com.quickvideo.app;
import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Presentation-only entry points. No update query runs on editor/home startup. */
public final class AppInfoEntry {
    private AppInfoEntry() {}
    public static void open(Activity a) { a.startActivity(new Intent(a, AppInfoActivity.class)); }
    public static String version(Activity a) {
        try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName; }
        catch (Exception missing) { return "—"; }
    }
    public static TextView button(Activity a) {
        TextView t = new TextView(a); t.setText("⋯"); t.setTextSize(25); t.setTextColor(AppUpdateBrand.SECONDARY);
        t.setGravity(Gravity.CENTER); t.setContentDescription(a.getString(R.string.update_info));
        t.setClickable(true); t.setFocusable(true);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(a,48), dp(a,48)));
        t.setOnClickListener(v -> open(a)); return t;
    }
    public static void bind(Activity a, TextView button) {
        button.setText("⋯"); button.setTextSize(25); button.setContentDescription(a.getString(R.string.update_info));
        button.setMinWidth(dp(a,48)); button.setMinHeight(dp(a,48));
        android.view.ViewGroup.LayoutParams lp = button.getLayoutParams(); lp.height=dp(a,48); button.setLayoutParams(lp);
        button.setOnClickListener(v -> open(a));
    }
    public static void attach(LinearLayout parent, Activity a) {
        LinearLayout row = new LinearLayout(a); row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(a,18),dp(a,16),dp(a,18),dp(a,16));
        GradientDrawable bg = new GradientDrawable(); bg.setColor(AppUpdateBrand.SURFACE); bg.setCornerRadius(dp(a,20)); row.setBackground(bg);
        TextView title = new TextView(a); title.setText(R.string.update_info); title.setTextSize(16); title.setTextColor(AppUpdateBrand.TEXT);
        TextView version = new TextView(a); version.setText(a.getString(R.string.update_version,version(a))); version.setTextSize(13); version.setTextColor(AppUpdateBrand.SECONDARY); version.setPadding(0,dp(a,5),0,dp(a,10));
        TextView action = new TextView(a); action.setText(R.string.update_check); action.setTextSize(14); action.setTextColor(AppUpdateBrand.ACCENT);
        row.addView(title); row.addView(version); row.addView(action); row.setMinimumHeight(dp(a,80));
        row.setClickable(true); row.setFocusable(true); row.setOnClickListener(v -> open(a));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,-2); lp.topMargin=dp(a,10); lp.bottomMargin=dp(a,18); parent.addView(row,lp);
    }
    private static int dp(Activity a,int n) { return Math.round(n*a.getResources().getDisplayMetrics().density); }
}
