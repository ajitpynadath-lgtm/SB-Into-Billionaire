package ae.sb.intobillionaire;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/** Offline payment reminders using AlarmManager (inexact while-idle alarms, no special permission). */
class Reminders {
    static final String CHANNEL = "sb_due";

    static void ensureChannel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Payment reminders", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("Card, loan and property payment reminders");
            ch.setLockscreenVisibility(android.app.Notification.VISIBILITY_PRIVATE);
            nm.createNotificationChannel(ch);
        }
    }

    static void scheduleAll(Context c, String json) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        if (am == null) return;
        SharedPreferences p = c.getSharedPreferences("sb_rem", Context.MODE_PRIVATE);
        // cancel previous alarms
        for (String code : p.getStringSet("codes", new HashSet<>())) {
            try { am.cancel(pi(c, Integer.parseInt(code), "", "")); } catch (Exception ignored) {}
        }
        Set<String> codes = new HashSet<>();
        try {
            JSONArray a = new JSONArray(json);
            long now = System.currentTimeMillis();
            for (int i = 0; i < a.length() && i < 60; i++) {
                JSONObject o = a.getJSONObject(i);
                long at = o.getLong("at");
                if (at <= now) continue;
                int code = o.getString("id").hashCode();
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c, code, o.optString("title"), o.optString("text")));
                codes.add(String.valueOf(code));
            }
        } catch (Exception ignored) {}
        p.edit().putStringSet("codes", codes).apply();
    }

    private static PendingIntent pi(Context c, int code, String title, String text) {
        Intent i = new Intent(c, ReminderReceiver.class);
        i.putExtra("title", title);
        i.putExtra("text", text);
        i.putExtra("code", code);
        return PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
