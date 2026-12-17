package cn.flow.book;

import static cn.flow.book.Ledger.*;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.*;

public class Pages extends AccessibilityService {
  static volatile boolean connected;
  long previous;

  protected void onServiceConnected() {
    connected = true;
  }

  public void onDestroy() {
    connected = false;
    super.onDestroy();
  }

  public void onInterrupt() {}

  public void onAccessibilityEvent(AccessibilityEvent e) {
    if (!Store.prefs(this).getBoolean("pages", false)
        || e.getPackageName() == null
        || e.getEventTime() - previous < 1000) return;
    String pkg = e.getPackageName().toString(), name = Listener.app(this, pkg);
    if (name.isEmpty()) return;
    previous = e.getEventTime();
    AccessibilityNodeInfo root = getRootInActiveWindow();
    if (root == null || !pkg.contentEquals(String.valueOf(root.getPackageName()))) return;
    StringBuilder text = new StringBuilder();
    int[] left = {120};
    if (!collect(root, text, left, 0)) return;
    String body = text.toString();
    if (!has(body, "(?:^|\\s)(支付成功|付款成功|还款成功|退款成功|下单成功|扣款成功)(?:\\s|$)")) return;
    Row r =
        parse(
            name,
            body,
            stamp(),
            pkg + "|" + hash(body) + "|" + System.currentTimeMillis() / 180000,
            true);
    if (r != null) Listener.receive(this, r);
  }

  // Skip pages with input fields (including chats), password fields and inaccessible text.
  boolean collect(AccessibilityNodeInfo node, StringBuilder text, int[] left, int depth) {
    if (depth > 22 || --left[0] < 0 || text.length() > 1800) return false;
    if (node.isEditable() || node.isPassword()) return false;
    if (node.isVisibleToUser() && node.getText() != null) text.append(node.getText()).append(' ');
    for (int i = 0; i < node.getChildCount(); i++) {
      AccessibilityNodeInfo child = node.getChild(i);
      if (child != null && !collect(child, text, left, depth + 1)) return false;
    }
    return true;
  }
}
