package cn.flow.book;

import static cn.flow.book.Ledger.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.time.*;
import java.time.format.*;
import java.util.*;

public class Main extends Activity {
  static final int INK = 0xff162e2b,
      GRAY = 0xff637871,
      TEAL = 0xff00725d,
      PAPER = 0xfff4f7f5,
      MINT = 0xffdef3e9,
      WHITE = Color.WHITE,
      LIME = 0xffc1f5a2,
      AMBER = 0xffa65316;

  int dp(int v) {
    return Math.round(getResources().getDisplayMetrics().density * v);
  }

  LinearLayout stack(boolean horizontal) {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(horizontal ? 0 : 1);
    if (horizontal) l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  void pad(View v, int x, int y) {
    v.setPadding(dp(x), dp(y), dp(x), dp(y));
  }

  void gap(LinearLayout p, int h) {
    p.addView(new Space(this), -1, dp(h));
  }

  void fill(LinearLayout p, View v) {
    p.addView(v, new LinearLayout.LayoutParams(0, -2, 1));
  }

  GradientDrawable bg(int color, int radius) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(dp(radius));
    return g;
  }

  TextView label(String s, int size, int color, boolean bold) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setIncludeFontPadding(false);
    t.setGravity(Gravity.CENTER_VERTICAL);
    if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setLineSpacing(dp(2), 1);
    return t;
  }

  void line(LinearLayout l, String s) {
    TextView t = label(s, 13, GRAY, false);
    pad(t, 0, 6);
    l.addView(t);
  }

  void press(View v, Runnable r) {
    v.setOnClickListener(x -> r.run());
  }

  TextView btn(String text, boolean primary, Runnable action) {
    TextView t = label(text, 14, primary ? WHITE : TEAL, true);
    t.setGravity(Gravity.CENTER);
    t.setMinHeight(dp(44));
    pad(t, 12, 9);
    t.setBackground(bg(primary ? TEAL : MINT, 14));
    press(t, action);
    return t;
  }

  void pair(LinearLayout l, View a, View b) {
    LinearLayout bar = stack(true);
    fill(bar, a);
    bar.addView(new Space(this), dp(10), 1);
    fill(bar, b);
    l.addView(bar);
  }

  LinearLayout card() {
    LinearLayout c = stack(false);
    c.setBackground(bg(WHITE, 20));
    pad(c, 16, 14);
    body.addView(c);
    gap(body, 14);
    return c;
  }

  void action(LinearLayout l, String title, String note, Runnable call) {
    LinearLayout row = stack(true), left = stack(false);
    pad(row, 0, 12);
    left.addView(label(title, 16, INK, true));
    if (!note.isEmpty()) {
      gap(left, 4);
      left.addView(label(note, 12, GRAY, false));
    }
    fill(row, left);
    row.addView(label("  ›", 22, GRAY, false));
    press(row, call);
    l.addView(row);
  }

  void toast(String text) {
    Toast.makeText(this, text, Toast.LENGTH_LONG).show();
  }

  SharedPreferences prefs;
  Ledger book = new Ledger();
  Ledger undo;
  int undoRevision = -1;

  void undoLast() {
    if (undo == null || rev != undoRevision) return;
    int expected = rev;
    Ledger before = undo;
    confirm("撤销上次修改？", "将回到上次保存前，包括整批导入或合并。", "撤销", () -> commit(before, expected, "已撤销"));
  }

  int rev = -1, tab = 0, limit = 60;
  LinearLayout root, body;
  ScrollView scroll;
  YearMonth month = YearMonth.now();
  String query = "", filter = "", from = "", to = "";
  boolean all = false;
  final BroadcastReceiver refresh =
      new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
          reload();
        }
      };

  public void onCreate(Bundle b) {
    super.onCreate(b);
    prefs = Store.prefs(this);
    root = stack(false);
    root.setBackgroundColor(PAPER);
    setContentView(root);
    if (Build.VERSION.SDK_INT >= 30) {
      getWindow().setDecorFitsSystemWindows(false);
      root.setOnApplyWindowInsetsListener(
          (v, i) -> {
            android.graphics.Insets in =
                i.getInsets(
                    WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
            v.setPadding(in.left, in.top, in.right, in.bottom);
            return i;
          });
    }
    if (Build.VERSION.SDK_INT >= 33)
      registerReceiver(refresh, new IntentFilter("cn.flow.book.UPDATE"), RECEIVER_NOT_EXPORTED);
    else registerReceiver(refresh, new IntentFilter("cn.flow.book.UPDATE"));
    Check.schedule(this);
  }

  protected void onDestroy() {
    unregisterReceiver(refresh);
    super.onDestroy();
  }

  protected void onResume() {
    super.onResume();
    reload();
  }

  public void onRequestPermissionsResult(int id, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(id, permissions, results);
    if (id == 1
        && results.length > 0
        && results[0] != android.content.pm.PackageManager.PERMISSION_GRANTED) {
      prefs.edit().putBoolean("alert", false).apply();
      Check.schedule(this);
      toast("系统未授权，仍可在首页查看预算");
    }
    if (rev >= 0) render();
  }

  void ui(Runnable r) {
    runOnUiThread(
        () -> {
          if (!isFinishing() && !isDestroyed()) r.run();
        });
  }

  void reload() {
    Store.queue.execute(
        () -> {
          try {
            Ledger data = Store.load(this);
            int revision = Store.revision;
            ui(
                () -> {
                  int y = scroll == null ? 0 : scroll.getScrollY();
                  book = data;
                  rev = revision;
                  render();
                  ScrollView sv = scroll;
                  sv.post(() -> sv.scrollTo(0, y));
                });
          } catch (Exception e) {
            ui(() -> info("无法打开账本", "请保留应用数据，检查手机空间和系统密钥。为保护原始文件，已停止写入。"));
          }
        });
  }

  void commit(Ledger data, int expected, String success) {
    Store.queue.execute(
        () -> {
          try {
            if (expected != Store.revision) throw new IOException("账本刚有新流水，请重新核对后保存");
            Ledger previous = Store.load(this);
            Store.save(this, data);
            int updated = Store.revision;
            ui(
                () -> {
                  undo = previous;
                  undoRevision = updated;
                  reload();
                  toast(success + "，可在「我的」撤销");
                });
          } catch (Exception e) {
            ui(
                () -> {
                  reload();
                  toast(e instanceof IOException ? e.getMessage() : "保存失败，请检查存储空间");
                });
          }
        });
  }

  Ledger copy() {
    try {
      return Vault.decode(Vault.encode(book));
    } catch (IOException ex) {
      throw new IllegalStateException(ex);
    }
  }

  void go(int i) {
    tab = i;
    limit = 60;
    render();
  }

  void flows(String key, String type, boolean any) {
    query = key;
    filter = type;
    all = any;
    from = to = "";
    go(1);
  }

  void render() {
    root.removeAllViews();
    scroll = new ScrollView(this);
    scroll.setVerticalScrollBarEnabled(false);
    body = stack(false);
    pad(body, 18, 12);
    scroll.addView(body, -1, -2);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout top = stack(true);
    body.addView(top);
    gap(body, 16);
    fill(top, label(new String[] {"青账", "流水", "统计", "我的"}[tab], 25, INK, true));
    if (tab != 3) {
      TextView date =
          btn(
              tab == 1 && all ? "全部日期 ▾" : month.getYear() + " 年 " + month.getMonthValue() + " 月 ▾",
              false,
              this::chooseMonth);
      top.addView(date);
    }
    book.rows.sort((a, b) -> b.time.compareTo(a.time));
    switch (tab) {
      case 0:
        home();
        break;
      case 1:
        flowList();
        break;
      case 2:
        stats();
        break;
      default:
        settings();
    }
    LinearLayout nav = stack(true);
    nav.setBackgroundColor(WHITE);
    pad(nav, 7, 7);
    for (int i = 0; i < 4; i++) {
      int n = i;
      LinearLayout item = stack(false);
      item.setGravity(Gravity.CENTER);
      pad(item, 0, 5);
      item.addView(new Symbol(i, i == tab ? TEAL : GRAY), dp(24), dp(24));
      gap(item, 3);
      TextView tv =
          label(new String[] {"首页", "流水", "统计", "我的"}[i], 12, i == tab ? TEAL : GRAY, i == tab);
      tv.setGravity(Gravity.CENTER);
      item.addView(tv);
      if (i == tab) item.setBackground(bg(MINT, 17));
      press(
          item,
          () -> {
            if (n == 1) flows("", "", false);
            else go(n);
          });
      fill(nav, item);
    }
    root.addView(nav);
  }

  class Symbol extends View {
    int id;
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    Symbol(int i, int color) {
      super(Main.this);
      id = i;
      p.setStyle(Paint.Style.STROKE);
      p.setStrokeWidth(1.9f);
      p.setStrokeCap(Paint.Cap.ROUND);
      p.setStrokeJoin(Paint.Join.ROUND);
      p.setColor(color);
    }

    protected void onDraw(Canvas c) {
      c.scale(getWidth() / 24f, getHeight() / 24f);
      if (id == 0) {
        Path path = new Path();
        path.moveTo(3, 10);
        path.lineTo(12, 3);
        path.lineTo(21, 10);
        path.lineTo(21, 21);
        path.lineTo(3, 21);
        path.close();
        c.drawPath(path, p);
        c.drawLine(10, 17, 14, 17, p);
      }
      if (id == 1) {
        c.drawRoundRect(4, 3, 20, 21, 3, 3, p);
        c.drawLine(8, 9, 16, 9, p);
        c.drawLine(8, 14, 13, 14, p);
      }
      if (id == 2) {
        p.setStrokeWidth(3.5f);
        c.drawLine(5, 14, 5, 20, p);
        c.drawLine(12, 4, 12, 20, p);
        c.drawLine(19, 9, 19, 20, p);
      }
      if (id == 3) {
        c.drawCircle(12, 7, 4, p);
        c.drawArc(4, 14, 20, 26, 180, 180, false, p);
      }
    }
  }

  void chooseMonth() {
    LinearLayout p = form();
    NumberPicker year = new NumberPicker(this), mo = new NumberPicker(this);
    year.setMinValue(2000);
    year.setMaxValue(LocalDate.now().getYear() + 1);
    year.setValue(month.getYear());
    mo.setMinValue(1);
    mo.setMaxValue(12);
    mo.setValue(month.getMonthValue());
    pair(p, year, mo);
    AlertDialog d =
        dialog(
            "选择月份",
            p,
            "查看",
            () -> {
              month = YearMonth.of(year.getValue(), mo.getValue());
              all = false;
              from = to = "";
              go(tab);
            });
    TextView reset =
        btn(
            tab == 1 ? "全部日期" : "回到本月",
            false,
            () -> {
              d.dismiss();
              month = YearMonth.now();
              all = tab == 1;
              from = to = "";
              go(tab);
            });
    p.addView(reset);
  }

  void meter(LinearLayout l, float ratio, int base, int color) {
    FrameLayout box = new FrameLayout(this);
    box.setBackground(bg(base, 8));
    View v = new View(this);
    v.setBackground(bg(color, 8));
    box.addView(v, 1, -1);
    box.addOnLayoutChangeListener(
        (a, b, c, d, e, f, g, h, i) -> {
          int w = (int) (box.getWidth() * Math.max(0, Math.min(1, ratio)));
          if (v.getWidth() != w) v.setLayoutParams(new FrameLayout.LayoutParams(w, -1));
        });
    l.addView(box, -1, dp(7));
  }

  LinearLayout data(String title, String value) {
    LinearLayout a = stack(false);
    a.addView(label(title, 12, 0xffc3e8da, false));
    gap(a, 4);
    a.addView(label(value, 18, WHITE, true));
    return a;
  }

  void home() {
    Summary s = book.summary(month, LocalDate.now());
    boolean now = month.equals(YearMonth.now());
    LinearLayout hero = card();
    pad(hero, 20, 20);
    GradientDrawable gradient =
        new GradientDrawable(
            GradientDrawable.Orientation.TL_BR, new int[] {0xff064b44, 0xff097760});
    gradient.setCornerRadius(dp(24));
    hero.setBackground(gradient);
    LinearLayout head = stack(true);
    fill(head, label(now ? "本月净消费" : "当月净消费", 14, WHITE, false));
    head.addView(label(now ? "预算设置  ›" : "查看流水  ›", 13, LIME, true));
    hero.addView(head);
    gap(hero, 8);
    hero.addView(label("¥ " + money(s.spent), 35, WHITE, true));
    gap(hero, 17);
    press(
        hero,
        () -> {
          if (now) budget();
          else flows("", "", false);
        });
    if (book.budget > 0 && now) {
      meter(hero, (float) (s.spent + s.held) / book.budget, 0xff438d7b, LIME);
      gap(hero, 9);
      hero.addView(
          label(
              "已占用 "
                  + Math.round((s.spent + s.held) * 100d / book.budget)
                  + "%    /    上限 ¥"
                  + money(book.budget),
              13,
              WHITE,
              false));
      gap(hero, 18);
      pair(hero, data("可用预算", "¥" + money(s.remaining)), data("待扣预留", "¥" + money(s.held)));
      gap(hero, 14);
      hero.addView(label(s.message, 14, s.level >= 2 ? 0xffffddaa : LIME, true));
      if (s.daysLeft > 0 && s.remaining > 0) {
        gap(hero, 4);
        hero.addView(label("明起剩 " + s.daysLeft + " 天，日均可用 ¥" + money(s.perDay), 12, WHITE, false));
      }
      if (s.daysLeft > 0 && LocalDate.now().getDayOfMonth() >= 5) {
        gap(hero, 5);
        hero.addView(label("按已记流水估算，月底约 ¥" + money(s.estimate), 12, WHITE, false));
      }
    } else hero.addView(label(now ? "设置花费上限，跟踪每天的可用额度" : "已扣除关联退款", 14, LIME, false));
    pair(body, btn("＋  记一笔", true, () -> editor(null)), btn("导入账单", false, () -> pickFile(10)));
    gap(body, 14);
    int pending = 0;
    for (Row r : book.rows) if (!r.live()) pending++;
    if (pending > 0)
      action(card(), "有 " + pending + " 笔待确认", "核对前不计入预算", () -> flows("", "待确认", true));
    if (!prefs.getBoolean("intro", false)) {
      LinearLayout setup = card();
      action(setup, "开启自动记账", "授权后，识别微信、支付宝、拼多多交易通知", () -> consent(false));
      action(setup, "第一次导入", "查看微信、支付宝导出及解压码说明", this::help);
      setup.addView(
          btn(
              "稍后在「我的」设置",
              false,
              () -> {
                prefs.edit().putBoolean("intro", true).apply();
                render();
              }));
    } else if (prefs.getBoolean("listen", false) && !Listener.connected)
      action(
          card(),
          "通知服务未连接",
          "可能漏记，点击检查系统授权",
          () -> open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
    if (prefs.getBoolean("error", false))
      action(
          card(),
          "曾有交易未能保存",
          "请导入账单核对，点此关闭提示",
          () -> {
            prefs.edit().remove("error").apply();
            render();
          });
    LinearLayout recent = card();
    action(recent, "最近流水", "", () -> flows("", "", false));
    int count = 0;
    for (Row r : book.rows)
      if (r.time.startsWith(month.toString()) && count++ < 5) display(recent, r);
    if (count == 0) line(recent, "本月暂无流水，可导入账单或记一笔。");
  }

  void display(LinearLayout p, Row r) {
    LinearLayout row = stack(true), left = stack(false);
    pad(row, 0, 12);
    boolean plain = r.kind.equals(BUY) && r.live();
    String tag = !r.live() ? "核" : plain ? r.cat.substring(0, 1) : r.kind.substring(0, 1);
    TextView badge = label(tag, 15, !r.live() ? AMBER : TEAL, true);
    badge.setGravity(Gravity.CENTER);
    badge.setBackground(bg(!r.live() ? 0xffffeddb : MINT, 13));
    row.addView(badge, dp(39), dp(39));
    row.addView(new Space(this), dp(11), 1);
    TextView title = label(r.title(), 15, INK, true);
    title.setSingleLine();
    title.setEllipsize(TextUtils.TruncateAt.END);
    left.addView(title);
    gap(left, 5);
    String detail =
        (r.source.isEmpty() || r.title().equals(r.source) ? "" : r.source + " · ")
            + r.channel
            + (r.fund.isEmpty() ? "" : " " + r.fund);
    TextView meta = label(r.time.substring(5, 16) + "  " + detail.trim(), 11, GRAY, false);
    meta.setSingleLine();
    meta.setEllipsize(TextUtils.TruncateAt.END);
    left.addView(meta);
    fill(row, left);
    LinearLayout right = stack(false);
    right.setGravity(Gravity.END);
    right.addView(
        label(
            "  "
                + (r.kind.equals(BACK) || r.kind.equals(IN) ? "+" : plain ? "−" : "")
                + "¥"
                + money(r.amount),
            15,
            plain ? INK : TEAL,
            true));
    gap(right, 4);
    right.addView(
        label(
            !r.live()
                ? "待确认"
                : plain
                    ? (book.refunded(r.id) > 0 ? "已退 ¥" + money(book.refunded(r.id)) : r.cat)
                    : r.kind,
            11,
            !r.live() ? AMBER : GRAY,
            false));
    row.addView(right);
    press(row, () -> editor(r));
    p.addView(row);
  }

  boolean visible(Row r) {
    String day = r.time.substring(0, 10);
    if (!all && !r.time.startsWith(month.toString())) return false;
    if (!from.isEmpty() && day.compareTo(from) < 0 || !to.isEmpty() && day.compareTo(to) > 0)
      return false;
    if (!filter.isEmpty() && !(filter.equals("待确认") ? !r.live() : r.kind.equals(filter)))
      return false;
    return query.isEmpty()
        || (r.search() + " " + money(r.amount))
            .toLowerCase(Locale.ROOT)
            .contains(query.toLowerCase(Locale.ROOT));
  }

  void flowList() {
    pair(body, btn("搜索与筛选", false, this::filters), btn("＋  记一笔", true, () -> editor(null)));
    gap(body, 10);
    String criteria = String.join("  ", filter, query, from, to).trim();
    if (!criteria.isEmpty()) action(body, criteria, "点击清除筛选", () -> flows("", "", all));
    LinearLayout l = card();
    int n = 0;
    for (Row r : book.rows) if (visible(r) && ++n <= limit) display(l, r);
    if (n == 0) line(l, "没有符合条件的交易");
    else if (n > limit)
      l.addView(
          btn(
              "加载更多  ·  共 " + n + " 笔",
              false,
              () -> {
                int y = scroll.getScrollY();
                limit += 60;
                render();
                scroll.post(() -> scroll.scrollTo(0, y));
              }));
    else line(l, "共 " + n + " 笔");
  }

  void filters() {
    LinearLayout l = form();
    EditText keyword = input(l, "商户、平台、支付方式、金额或备注", query);
    String[] opts = {"全部类型", "待确认", BUY, BACK, PAY, HOLD, IN, MOVE, FEE, VOID};
    Spinner type = select(l, "交易类型", opts, filter);
    EditText start = input(l, "开始日期（可空）", from), end = input(l, "结束日期（可空）", to);
    start.setHint("2026-01-01");
    end.setHint("2026-12-31");
    dialog(
        "筛选流水",
        l,
        "应用",
        () -> {
          String a = value(start), b = value(end);
          if (!a.isEmpty()) LocalDate.parse(a);
          if (!b.isEmpty()) LocalDate.parse(b);
          if (!a.isEmpty() && !b.isEmpty() && a.compareTo(b) > 0)
            throw new IllegalArgumentException("开始日期晚于结束日期");
          from = a;
          to = b;
          query = value(keyword);
          filter = type.getSelectedItemPosition() == 0 ? "" : type.getSelectedItem().toString();
          if (!from.isEmpty() || !to.isEmpty()) all = true;
          go(1);
        });
  }

  void stats() {
    Summary s = book.summary(month, LocalDate.now());
    LinearLayout c = card();
    line(c, "净消费  ·  退款归回原购买月份");
    c.addView(label("¥ " + money(s.spent), 30, INK, true));
    gap(c, 15);
    c.addView(
        new View(this) {
          protected void onDraw(Canvas canvas) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            long max = 1;
            for (long v : s.daily) max = Math.max(v, max);
            float step = (float) getWidth() / s.daily.length;
            for (int i = 0; i < s.daily.length; i++) {
              float height = Math.max(dp(3), s.daily[i] * (float) getHeight() / max);
              p.setColor(s.daily[i] == 0 ? MINT : TEAL);
              canvas.drawRoundRect(
                  i * step, getHeight() - height, (i + .68f) * step, getHeight(), dp(3), dp(3), p);
            }
          }
        },
        -1,
        dp(94));
    line(c, "1 日                         15 日                       " + s.daily.length + " 日");
    if (s.spent == 0) line(c, "当月还没有已确认的净消费");
    else {
      ranks("消费分类", s.cats, s.spent);
      ranks("购买平台", s.sources, s.spent);
      ranks("支付渠道", s.channels, s.spent);
      ranks("资金方式", s.funds, s.spent);
    }
    LinearLayout extras = card();
    extras.addView(label("其他流水  ·  不重复计入消费", 15, INK, true));
    for (String k : new String[] {BACK, PAY, HOLD, MOVE, IN}) {
      long total = 0;
      for (Row r : book.rows)
        if (r.live() && r.kind.equals(k) && r.time.startsWith(month.toString())) total += r.amount;
      action(extras, k, "¥" + money(total), () -> flows("", k, false));
    }
  }

  void ranks(String name, Map<String, Long> map, long total) {
    LinearLayout p = card();
    p.addView(label(name, 16, INK, true));
    gap(p, 5);
    ArrayList<String> list = new ArrayList<>(map.keySet());
    list.sort((a, b) -> Long.compare(map.get(b), map.get(a)));
    for (String key : list) {
      long n = map.get(key);
      LinearLayout row = stack(true);
      pad(row, 0, 10);
      fill(row, label(key, 14, INK, false));
      row.addView(
          label("¥" + money(n) + "    " + Math.round(n * 100d / total) + "%", 14, TEAL, true));
      p.addView(row);
      meter(p, (float) n / total, MINT, TEAL);
      gap(p, 5);
      if (!key.equals("未识别")) press(row, () -> flows(key, "", false));
    }
  }

  LinearLayout form() {
    LinearLayout l = stack(false);
    pad(l, 22, 8);
    return l;
  }

  AlertDialog dialog(String title, LinearLayout form, String ok, Runnable action) {
    ScrollView sv = new ScrollView(this);
    sv.addView(form);
    AlertDialog d =
        new AlertDialog.Builder(this)
            .setTitle(title)
            .setView(sv)
            .setNegativeButton("取消", null)
            .setPositiveButton(ok, null)
            .create();
    d.show();
    d.getButton(-1)
        .setOnClickListener(
            v -> {
              try {
                action.run();
                d.dismiss();
              } catch (DateTimeException ex) {
                toast("日期格式有误，请检查日期和时间");
              } catch (IllegalArgumentException ex) {
                toast(ex.getMessage());
              }
            });
    return d;
  }

  EditText input(LinearLayout p, String title, String text) {
    line(p, title);
    EditText t = new EditText(this);
    t.setSingleLine();
    t.setTextSize(16);
    t.setText(text);
    t.setTextColor(INK);
    p.addView(t);
    return t;
  }

  EditText amount(LinearLayout p, String title, long n) {
    EditText v = input(p, title, n == 0 ? "" : money(n));
    v.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    v.setHint("0.00");
    return v;
  }

  String value(EditText v) {
    return v.getText().toString().trim();
  }

  Spinner select(LinearLayout l, String title, String[] values, String selected) {
    line(l, title);
    Spinner s = new Spinner(this);
    ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
    a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
    s.setAdapter(a);
    s.setSelection(Math.max(0, Arrays.asList(values).indexOf(selected)));
    l.addView(s, -1, dp(44));
    return s;
  }

  void info(String title, String message) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(message)
        .setPositiveButton("知道了", null)
        .show();
  }

  void confirm(String title, String msg, String action, Runnable call) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(msg)
        .setPositiveButton(action, (x, y) -> call.run())
        .setNegativeButton("取消", null)
        .show();
  }

  void budget() {
    LinearLayout l = form();
    int expected = rev;
    Ledger data = copy();
    EditText n = amount(l, "每月花费上限（元）", data.budget);
    line(l, "按自然月滚动，留空可关闭。净消费和未结清的待扣款都占用额度，偿还本金不占用。");
    line(l, "月初前 4 天暂不预测。之后参考近 7 天和本月日均消费，权重分别为 60% 和 40%。一次性大额不参与外推。账单不全时预测可能偏低。");
    dialog(
        "预算设置",
        l,
        "保存",
        () -> {
          data.budget = value(n).isEmpty() ? 0 : cents(value(n));
          commit(data, expected, "预算已更新");
        });
  }

  void editor(Row current) {
    int expected = rev;
    Ledger data = copy();
    Row r = current == null ? new Row() : data.get(current.id);
    LinearLayout l = form();
    if (!r.live()) l.addView(label(r.review, 14, AMBER, true));
    EditText amt = amount(l, "金额（元）", r.amount);
    EditText shop = input(l, "商户或商品", r.shop);
    Spinner type = select(l, "类型", TYPES, r.kind), cat = select(l, "消费分类", CATS, r.cat);
    EditText time = input(l, "发生时间", r.time);
    press(
        time,
        () -> {
          LocalDateTime now;
          try {
            now = LocalDateTime.parse(value(time), TIME);
          } catch (Exception e) {
            now = LocalDateTime.now();
          }
          LocalDateTime t = now;
          new DatePickerDialog(
                  this,
                  (v, y, m, d) ->
                      new TimePickerDialog(
                              this,
                              (w, h, mi) ->
                                  time.setText(LocalDateTime.of(y, m + 1, d, h, mi).format(TIME)),
                              t.getHour(),
                              t.getMinute(),
                              true)
                          .show(),
                  t.getYear(),
                  t.getMonthValue() - 1,
                  t.getDayOfMonth())
              .show();
        });
    time.setFocusable(false);
    EditText platform = input(l, "购买平台 / 来源", r.source),
        channel = input(l, "支付渠道（微信支付、支付宝等）", r.channel),
        fund = input(l, "资金方式（零钱、花呗、银行卡等）", r.fund),
        note = input(l, "说明", r.note);
    CheckBox once = new CheckBox(this);
    once.setText("一次性支出，不外推到月底");
    once.setChecked(r.once);
    l.addView(once);
    ArrayList<String> ids = new ArrayList<>(), names = new ArrayList<>();
    ids.add("");
    names.add("不关联");
    for (Row q : data.rows)
      if (q != r && q.live() && (q.purchase() || q.kind.equals(HOLD))) {
        ids.add(q.id);
        names.add(
            q.time.substring(0, 10) + "  " + q.title() + "  ¥" + money(q.amount) + "  " + q.kind);
      }
    Spinner parent = select(l, "退款必选原消费，扣款可选待扣单，重复凭证可合并", names.toArray(new String[0]), "");
    parent.setSelection(Math.max(0, ids.indexOf(r.link)));
    line(
        l,
        "记录来源  "
            + r.origin
            + (r.settled.isEmpty() ? "" : "\n结算时间  " + r.settled)
            + (r.ref.isEmpty() ? "" : "\n交易号  " + r.ref)
            + (r.order.isEmpty() ? "" : "\n订单号  " + r.order));
    if (r.purchase() && current != null)
      for (Row q : data.rows)
        if (q.link.equals(r.id) && q.kind.equals(BACK))
          line(l, "关联退款  " + q.time + "  ¥" + money(q.amount));
    String oldKind = r.kind;
    if (!r.live() && r.kind.equals(BUY)) line(l, "若与已有交易重复，请在上方选择对应记录后确认合并。保留「不关联」将新增一笔消费。");
    AlertDialog d =
        dialog(
            current == null ? "记一笔" : "流水详情",
            l,
            r.live() ? "保存" : "核对并入账",
            () -> {
              long cost = cents(value(amt));
              if (cost == 0) throw new IllegalArgumentException("金额需大于零");
              String kind = type.getSelectedItem().toString(),
                  link = ids.get(parent.getSelectedItemPosition());
              LocalDateTime.parse(value(time), TIME);
              if (value(time).compareTo(stamp()) > 0)
                throw new IllegalArgumentException("不能选择未来时间");
              if (value(shop).isEmpty() && value(platform).isEmpty() && kind.equals(BUY))
                throw new IllegalArgumentException("请填写商户或购买来源");
              long refunded = data.refunded(r.id);
              if (refunded > 0 && (!(kind.equals(BUY) || kind.equals(FEE)) || cost < refunded))
                throw new IllegalArgumentException("请先处理已关联的退款");
              Row target = data.get(link);
              if (kind.equals(BACK)) {
                if (target == null
                    || !target.purchase()
                    || target.amount
                        < data.refunded(link)
                            - (r.live() && r.link.equals(link) && r.kind.equals(BACK)
                                ? r.amount
                                : 0)
                            + cost) throw new IllegalArgumentException("请关联原消费，累计退款不可超过原金额");
              } else if (target != null) {
                if (target.amount != cost
                    || refunded > 0
                    || !(target.kind.equals(HOLD) && (kind.equals(BUY) || kind.equals(VOID))
                        || kind.equals(target.kind)))
                  throw new IllegalArgumentException("关联仅适用于等额重复凭证、待扣结算或退款");
              }
              r.amount = cost;
              r.kind = kind;
              r.time = value(time);
              r.shop = value(shop);
              r.source = value(platform);
              r.cat = cat.getSelectedItem().toString();
              if (current == null && r.cat.equals("其他")) r.cat = category(r.shop + " " + r.source);
              r.channel = value(channel);
              r.fund = value(fund);
              r.note = value(note);
              r.once = once.isChecked();
              r.review = "";
              if (kind.equals(BACK)) r.link = link;
              else if (target != null) {
                confirm(
                    "合并两条流水？",
                    "将这笔记录关联到「" + target.title() + "」，仅保留一笔。",
                    "确认关联",
                    () -> {
                      if (target.kind.equals(HOLD)) data.settle(target, r);
                      else target.enrich(r);
                      data.rows.remove(r);
                      commit(data, expected, "已关联");
                    });
                return;
              } else r.link = "";
              if (oldKind.equals(HOLD) && kind.equals(BUY)) r.settled = stamp();
              if (current == null) data.rows.add(r);
              commit(data, expected, "已保存");
            });
    if (current != null)
      l.addView(
          btn(
              "删除此记录",
              false,
              () -> {
                if (data.refunded(r.id) > 0) {
                  toast("请先处理关联退款");
                  return;
                }
                confirm(
                    "删除这笔记录？",
                    "将移除该笔流水，后续重复导入相同凭证时会跳过。",
                    "删除",
                    () -> {
                      d.dismiss();
                      data.rows.remove(r);
                      if (!r.keys.isEmpty()) Collections.addAll(data.ignored, r.keys.split("\\|"));
                      commit(data, expected, "已删除");
                    });
              }));
  }

  void open(String name) {
    try {
      startActivity(new Intent(name));
    } catch (ActivityNotFoundException e) {
      toast("请在系统设置中搜索对应权限");
    }
  }

  void consent(boolean page) {
    String pref = page ? "pages" : "listen",
        settings =
            page
                ? Settings.ACTION_ACCESSIBILITY_SETTINGS
                : Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS;
    String note =
        page
            ? "无障碍权限可读取屏幕内容。青账仅检查所选应用的可见付款页文字，识别到的候选需要确认。不会截图或自动点击。可能漏记或误识别。"
            : "系统授权范围可包含其他通知及私密信息。青账只解析勾选应用的交易通知，保留结构化交易字段，不存整条通知。无法读取应用内未发通知的交易。";
    AlertDialog.Builder a =
        new AlertDialog.Builder(this)
            .setTitle(page ? "可选付款页识别" : "自动记账")
            .setMessage(note + "\n\n全部在本机处理。可随时从系统设置撤销权限。")
            .setNegativeButton("取消", null)
            .setPositiveButton(
                "同意并去设置",
                (d, i) -> {
                  prefs.edit().putBoolean(pref, true).putBoolean("intro", true).apply();
                  open(settings);
                });
    if (prefs.getBoolean(pref, false))
      a.setNeutralButton(
          "停止解析",
          (d, i) -> {
            prefs.edit().putBoolean(pref, false).apply();
            render();
            toast("已停用解析，可在系统设置中撤销权限");
          });
    a.show();
  }

  void settings() {
    LinearLayout c = card();
    action(c, "月度预算", book.budget == 0 ? "尚未设置" : "¥" + money(book.budget), this::budget);
    boolean alerts = prefs.getBoolean("alert", false);
    action(
        c,
        "预算提醒",
        alerts
            ? (getSystemService(NotificationManager.class).areNotificationsEnabled()
                ? "已开启 · 22:00 至 08:00 免打扰"
                : "系统通知已关闭")
            : "关闭 · 点击启用",
        () -> {
          prefs.edit().putBoolean("alert", !alerts).apply();
          Check.schedule(this);
          if (!alerts && Build.VERSION.SDK_INT >= 33)
            requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 1);
          if (alerts) getSystemService(NotificationManager.class).cancel(19);
          render();
        });
    LinearLayout auto = card();
    action(
        auto,
        "通知记账",
        (!prefs.getBoolean("listen", false) ? "未启用" : Listener.connected ? "已连接" : "等待系统授权或重连")
            + "\n最近识别  "
            + prefs.getString("last", "暂无"),
        () -> consent(false));
    action(
        auto,
        "付款页识别 · 可选",
        !prefs.getBoolean("pages", false)
            ? "关闭 · 需无障碍授权"
            : Pages.connected ? "已连接 · 仅生成待确认项" : "等待授权或重连",
        () -> consent(true));
    line(auto, "允许识别的应用");
    for (String pkg :
        new String[] {"com.tencent.mm", "com.eg.android.AlipayGphone", "com.xunmeng.pinduoduo"}) {
      Switch sw = new Switch(this);
      sw.setText(pkg.endsWith(".mm") ? "微信" : pkg.endsWith("pinduoduo") ? "拼多多" : "支付宝");
      sw.setChecked(prefs.getBoolean(pkg, true));
      sw.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean(pkg, on).apply());
      auto.addView(sw, -1, dp(46));
    }
    action(
        auto,
        "vivo 设置与漏记排查",
        "通知、后台运行及受限制设置",
        () ->
            info(
                "在 vivo X200s 上",
                "先确保付款应用能显示通知详情。搜索系统设置里的「通知使用权」，确认青账已开启。若安装来源触发受限制设置，请先核实安装包来源和签名。\n\n"
                    + "若锁屏后经常漏记，再在设置中搜索「自启动」「后台耗电管理」并检查青账的限制。菜单随系统版本变化。\n\n"
                    + "支付凭证若只出现在应用内，通知监听无法读取。可选用付款页核对或导入账单。"));
    LinearLayout files = card();
    if (undo != null && undoRevision == rev)
      action(files, "撤销上次修改", "仅当账本未再次变化且未退出时可用", this::undoLast);
    action(files, "导入微信 / 支付宝账单", "支持加密 ZIP、CSV、XLSX", () -> pickFile(10));
    action(files, "怎么导入？", "", this::help);
    action(files, "加密备份", "换机或卸载前请先备份", () -> pickFile(11));
    action(files, "恢复备份", "确认后替换本机所有账目及月预算", () -> pickFile(12));
    action(
        files,
        "青账  0.1.0",
        "离线个人版 · 隐私与许可",
        () ->
            info(
                "青账",
                "无网络权限。账本使用系统密钥加密，仅存本机，系统可访问的通知范围大于本应用实际处理范围。已导出文件由你自行保管。卸载会清除本机账本。\n\n"
                    + "压缩包解析使用 Zip4j 2.11.5，Apache License 2.0，许可文本随 APK 附带。"));
  }

  void help() {
    info(
        "账单导入",
        "微信  ·  我 → 服务 → 钱包 → 账单，查找「下载账单」或「常见问题」，选择个人对账。\n\n"
            + "支付宝  ·  我的 → 账单，在更多选项里查找「开具交易流水」或「下载账单」，选择个人对账。菜单会随版本变化。\n\n"
            + "保存邮件附件到手机，回到首页点「导入账单」，选 ZIP 并输入平台提供的文件解压码，核对预览后确认。也可以选解压后的 CSV 或 XLSX。\n\n"
            + "无需输入支付密码。建议按月导入，退款和疑似重复项在待确认中处理。");
  }

  void pickFile(int request) {
    Intent i =
        new Intent(request == 11 ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
    i.addCategory(Intent.CATEGORY_OPENABLE);
    i.setType(request == 11 ? "application/octet-stream" : "*/*");
    if (request == 11) i.putExtra(Intent.EXTRA_TITLE, "青账-" + LocalDate.now() + ".flow");
    try {
      startActivityForResult(i, request);
    } catch (ActivityNotFoundException ex) {
      toast("未找到系统文件选择器");
    }
  }

  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK || data == null || data.getData() == null) return;
    Uri uri = data.getData();
    if (request == 10) process(uri, 10, "");
    else password(uri, request);
  }

  void password(Uri uri, int request) {
    LinearLayout l = form();
    EditText pw = input(l, request == 10 ? "请输入文件解压码，切勿输入支付密码" : "备份密码至少 8 位，遗失后无法找回", "");
    pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    dialog(
        request == 10 ? "加密账单" : request == 11 ? "设置备份密码" : "解密备份",
        l,
        "继续",
        () -> {
          if (value(pw).length() < (request == 10 ? 1 : 8))
            throw new IllegalArgumentException("请检查密码长度");
          process(uri, request, value(pw));
        });
  }

  void process(Uri uri, int request, String pass) {
    AlertDialog progress =
        new AlertDialog.Builder(this)
            .setMessage(request == 10 ? "正在解析并检查重复项…" : "正在处理加密备份…")
            .setCancelable(false)
            .show();
    Store.queue.execute(
        () -> {
          try {
            Ledger snapshot = Store.load(this);
            int expected = Store.revision;
            if (request == 11) {
              byte[] bytes = Vault.backup(true, pass, Vault.encode(snapshot));
              if (bytes.length > Bills.LIMIT) throw new IOException("备份超过 16 MB");
              try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                out.write(bytes);
              }
              ui(
                  () -> {
                    progress.dismiss();
                    toast("已生成加密备份");
                  });
              return;
            }
            byte[] bytes;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
              bytes = Bills.read(in);
            }
            if (request == 12) {
              Ledger restored = Vault.decode(Vault.backup(false, pass, bytes));
              ui(
                  () -> {
                    progress.dismiss();
                    confirm(
                        "恢复 " + restored.rows.size() + " 条流水？",
                        "将覆盖本机的 " + snapshot.rows.size() + " 条流水和预算。建议先单独备份当前账本。",
                        "覆盖恢复",
                        () -> commit(restored, expected, "已恢复"));
                  });
              return;
            }
            Bills bills = Bills.load(bytes, pass);
            bills.entries.sort(Comparator.comparing(r -> r.time));
            Map<String, Integer> count = new HashMap<>();
            StringBuilder sample = new StringBuilder();
            for (Row r : bills.entries) {
              String result = snapshot.accept(r);
              count.merge(result, 1, Integer::sum);
              if (result.equals("新增") && sample.length() < 140)
                sample
                    .append("\n")
                    .append(r.time, 5, 10)
                    .append("  ")
                    .append(r.title(), 0, Math.min(13, r.title().length()))
                    .append("  ")
                    .append(r.kind)
                    .append(" ¥")
                    .append(money(r.amount));
            }
            String message =
                "新增 "
                    + count.getOrDefault("新增", 0)
                    + "    关联 "
                    + count.getOrDefault("关联", 0)
                    + "    重复 "
                    + count.getOrDefault("跳过", 0)
                    + "\n待确认 "
                    + count.getOrDefault("待确认", 0)
                    + "    无效或未完成 "
                    + bills.skipped
                    + "\n"
                    + sample
                    + "\n\n待确认项不影响支出。请检查退款、转账和待扣记录。";
            ui(
                () -> {
                  progress.dismiss();
                  confirm(
                      bills.channel + " · 导入预览",
                      message,
                      "确认导入",
                      () -> commit(snapshot, expected, "账单已导入"));
                });
          } catch (Bills.Password pw) {
            ui(
                () -> {
                  progress.dismiss();
                  password(uri, request);
                });
          } catch (Exception ex) {
            ui(
                () -> {
                  progress.dismiss();
                  if (request == 12 || request == 10 && !pass.isEmpty())
                    confirm("未能解密", "请检查密码和文件格式。账本未更改。", "重新输入", () -> password(uri, request));
                  else
                    info(
                        "处理失败",
                        ex instanceof IOException && ex.getMessage() != null
                            ? ex.getMessage()
                            : "请检查文件格式、读写权限与剩余空间");
                });
          }
        });
  }
}
