package cn.flow.book;

import android.app.*;
import android.app.job.*;
import android.content.*;
import java.time.*;

public class Check extends JobService {
  static void schedule(Context c) {
    JobScheduler js = c.getSystemService(JobScheduler.class);
    if (!Store.prefs(c).getBoolean("alert", false)) {
      js.cancel(19);
      return;
    }
    if (js.getPendingJob(19) == null)
      js.schedule(
          new JobInfo.Builder(19, new ComponentName(c, Check.class))
              .setPeriodic(4 * 3600000L)
              .build());
  }

  public boolean onStartJob(JobParameters params) {
    Store.queue.execute(
        () -> {
          try {
            evaluate(this, Store.load(this));
          } catch (Exception ignored) {
          }
          jobFinished(params, false);
        });
    return true;
  }

  public boolean onStopJob(JobParameters params) {
    return false;
  }

  static void evaluate(Context c, Ledger book) {
    SharedPreferences p = Store.prefs(c);
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    if (!p.getBoolean("alert", false) || !nm.areNotificationsEnabled() || book.budget == 0) return;
    LocalDateTime t = LocalDateTime.now();
    Ledger.Summary s = book.summary(YearMonth.now(), t.toLocalDate());
    long now = System.currentTimeMillis();
    if (s.level < 2) {
      p.edit().remove("since").apply();
      nm.cancel(19);
      return;
    }
    if (s.level == 2) {
      if (!p.contains("since")) {
        p.edit().putLong("since", now).apply();
        return;
      }
      if (now - p.getLong("since", now) < 24 * 3600000L) return;
    }
    if (t.getHour() < 8
        || t.getHour() >= 22
        || p.getString("sent", "").equals(t.toLocalDate().toString())) return;
    if (now - p.getLong("at", 0) < 72 * 3600000L && s.level <= p.getInt("level", 0)) return;
    nm.createNotificationChannel(
        new NotificationChannel("budget", "预算提醒", NotificationManager.IMPORTANCE_DEFAULT));
    nm.notify(
        19,
        new Notification.Builder(c, "budget")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("青账 · 本月预算")
            .setContentText(s.message)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(
                PendingIntent.getActivity(
                    c, 0, new Intent(c, Main.class), PendingIntent.FLAG_IMMUTABLE))
            .build());
    p.edit()
        .putLong("at", now)
        .putInt("level", s.level)
        .putString("sent", t.toLocalDate().toString())
        .apply();
  }
}
