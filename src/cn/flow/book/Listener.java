package cn.flow.book;

import static cn.flow.book.Ledger.*;

import android.app.*;
import android.content.*;
import android.os.*;
import android.service.notification.*;
import java.time.*;

public class Listener extends NotificationListenerService {
  static volatile boolean connected;

  public void onListenerConnected() {
    connected = true;
  }

  public void onListenerDisconnected() {
    connected = false;
  }

  public void onDestroy() {
    connected = false;
    super.onDestroy();
  }

  static String app(Context c, String pkg) {
    if (!Store.prefs(c).getBoolean(pkg, true)) return "";
    switch (pkg) {
      case "com.tencent.mm":
        return "微信";
      case "com.eg.android.AlipayGphone":
        return "支付宝";
      case "com.xunmeng.pinduoduo":
        return "拼多多";
      default:
        return "";
    }
  }

  public void onNotificationPosted(StatusBarNotification sbn) {
    String name = app(this, sbn.getPackageName());
    if (name.isEmpty() || !Store.prefs(this).getBoolean("listen", false)) return;
    Notification n = sbn.getNotification();
    if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
    Bundle e = n.extras;
    if (e == null) return;
    String title = e.getCharSequence(Notification.EXTRA_TITLE, "").toString().trim();
    if (name.equals("微信")
        && !title.equals("微信支付")
        && !title.equals("微信收款助手")
        && !title.equals("服务通知")) return;
    String body =
        e.getCharSequence(
                Notification.EXTRA_BIG_TEXT, e.getCharSequence(Notification.EXTRA_TEXT, ""))
            .toString();
    if (body.trim().isEmpty()) return;
    long ts = sbn.getPostTime();
    String time =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(ts), ZoneId.systemDefault()).format(TIME);
    Row row = parse(name, title + " " + body, time, sbn.getKey() + "|" + ts, false);
    if (row != null) receive(this, row);
  }

  static void receive(Context c, Row row) {
    Context app = c.getApplicationContext();
    Store.queue.execute(
        () -> {
          try {
            Ledger book = Store.load(app);
            if (book.accept(row).equals("跳过")) return;
            Store.save(app, book);
            Store.prefs(app).edit().putString("last", stamp()).apply();
            app.sendBroadcast(new Intent("cn.flow.book.UPDATE").setPackage(app.getPackageName()));
            Check.evaluate(app, book);
          } catch (Exception ex) {
            Store.prefs(app).edit().putBoolean("error", true).apply();
          }
        });
  }
}
