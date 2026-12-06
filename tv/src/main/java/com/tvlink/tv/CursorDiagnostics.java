package com.tvlink.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.widget.ScrollView;
import android.widget.TextView;

/** Local, bounded lifecycle history. Does not collect audio, tokens or filenames. */
final class CursorDiagnostics {
    private CursorDiagnostics() {}
    static synchronized void record(Context context, String event) {
        try {
            android.content.SharedPreferences prefs = context.getSharedPreferences("cursor_diagnostics", 0);
            String time = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
            String history = prefs.getString("history", "");
            String[] lines = history.split("\n");
            StringBuilder result = new StringBuilder();
            for (int i = Math.max(0, lines.length - 23); i < lines.length; i++) {
                if (!lines[i].isEmpty()) result.append(lines[i]).append('\n');
            }
            result.append(time).append("  ").append(event.replace('\n', ' ').replace('\r', ' '));
            // Commit lifecycle events before a possible process termination.
            prefs.edit().putString("history", result.toString()).commit();
        } catch (RuntimeException ignored) { /* Diagnostics must not stop the service. */ }
    }

    private static String report(Context context) {
        String state = "Unknown";
        try {
            String services = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            ComponentName target = new ComponentName(context, CursorService.class);
            boolean selected = false;
            if (services != null) for (String entry : services.split(":")) {
                if (target.equals(ComponentName.unflattenFromString(entry))) selected = true;
            }
            state = selected ? "ON" : "OFF";
        } catch (RuntimeException ignored) {}
        String history = context.getSharedPreferences("cursor_diagnostics", 0).getString("history", "");
        return "Android: " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")"
                + "\nDevice: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + "\nPackage: " + context.getPackageName()
                + "\nAccessibility setting: " + state
                + "\nService connected: " + (CursorService.connected() ? "Yes" : "No")
                + "\nReceiver ready: " + (CursorService.enabled() ? "Yes" : "No")
                + "\n\nRecent events\n" + (history.isEmpty() ? "No service events recorded." : history)
                + "\n\nIf activation returns to OFF without a service event, TVLink cannot determine the system's reason. Abrupt process termination may have no final event.";
    }

    static void show(Activity activity) {
        TextView text = new TextView(activity);
        text.setTextSize(16);
        int padding = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        text.setPadding(padding, padding, padding, padding);
        text.setText(report(activity));
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(text);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Cursor diagnostics")
                .setView(scroll).setPositiveButton("Close", null).setNeutralButton("Refresh", null).create();
        dialog.setOnShowListener(unused -> dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(view -> text.setText(report(activity))));
        dialog.show();
    }
}
