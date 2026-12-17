package cn.flow.book;

import java.math.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.*;

final class Ledger {
  static final String BUY = "消费",
      HOLD = "待扣",
      BACK = "退款",
      PAY = "还款",
      FEE = "手续费",
      MOVE = "转账",
      IN = "收入",
      VOID = "取消";
  static final String[] TYPES = {BUY, HOLD, BACK, PAY, FEE, MOVE, IN, VOID};
  static final String[] CATS = {"购物", "餐饮", "交通", "日用", "居住", "娱乐", "医疗", "学习", "其他"};
  static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);

  static String stamp() {
    return LocalDateTime.now().format(TIME);
  }

  static String hash(String s) {
    return UUID.nameUUIDFromBytes(s.getBytes(StandardCharsets.UTF_8)).toString();
  }

  static boolean has(String s, String regex) {
    return Pattern.compile(regex).matcher(s).find();
  }

  static String pick(String s, String re) {
    Matcher m = Pattern.compile(re).matcher(s);
    return m.find() ? m.group(1).trim() : "";
  }

  static long cents(String s) {
    String n = s.replaceAll("[¥￥元,，\\s]", "");
    if (!n.matches("[+-]?\\d{1,9}(\\.\\d{1,2})?"))
      throw new IllegalArgumentException("请输入最多两位小数的金额");
    return new BigDecimal(n).abs().movePointRight(2).longValueExact();
  }

  static String money(long n) {
    return BigDecimal.valueOf(n, 2).toPlainString();
  }

  static String category(String s) {
    String[] keys = {
      "淘宝|京东|拼多多|天猫|购物",
      "餐|咖啡|饭|面馆|茶|美团|外卖|饿了么|汉堡|甜品|烧烤|食品",
      "出行|地铁|公交|滴滴|加油|停车|铁路|打车|车票",
      "超市|便利店|日用|市场",
      "房租|物业|电费|水费|燃气",
      "游戏|影院|会员|娱乐",
      "医院|药房|诊所",
      "书店|课程|学费"
    };
    for (int i = 1; i < keys.length; i++) if (has(s, keys[i])) return CATS[i];
    return has(s, keys[0]) ? CATS[0] : "其他";
  }

  static String platform(String s) {
    return pick(s, "(拼多多|淘宝|天猫|美团|京东|饿了么|滴滴出行|抖音|小红书|唯品会|快手)");
  }

  static String funds(String s) {
    return pick(
        s, "(花呗(?:分期)?|零钱通|零钱|余额宝|支付宝余额|信用卡|储蓄卡|银行卡|[\\u4e00-\\u9fa5]{2,6}银行(?:\\(\\d{4}\\))?)");
  }

  static final class Row {
    String id = UUID.randomUUID().toString(),
        time = stamp(),
        kind = BUY,
        shop = "",
        source = "",
        channel = "",
        fund = "",
        cat = "其他",
        origin = "手记",
        ref = "",
        order = "",
        link = "",
        review = "",
        note = "",
        keys = "",
        settled = "";
    long amount;
    boolean once;

    String title() {
      return !shop.isEmpty() ? shop : !source.isEmpty() ? source : kind;
    }

    String search() {
      return String.join(
          " ", time, kind, shop, source, channel, fund, cat, origin, ref, order, note, review);
    }

    boolean live() {
      return review.isEmpty();
    }

    boolean purchase() {
      return kind.equals(BUY) || kind.equals(FEE);
    }

    boolean includes(String key) {
      return !key.isEmpty() && keys.contains(key);
    }

    void mark(String key) {
      if (!key.isEmpty() && !includes(key)) keys += (keys.isEmpty() ? "" : "|") + key;
    }

    void enrich(Row b) {
      if (source.isEmpty()) source = b.source;
      if (shop.isEmpty()) shop = b.shop;
      if (channel.isEmpty()) channel = b.channel;
      if (fund.isEmpty()) fund = b.fund;
      if (order.isEmpty()) order = b.order;
      if (ref.isEmpty() && channel.equals(b.channel)) ref = b.ref;
      if (cat.equals("其他")) cat = b.cat;
      if (!origin.contains(b.origin)) origin += " · " + b.origin;
      for (String k : b.keys.split("\\|")) mark(k);
    }
  }

  static Row parse(String app, String s, String time, String key, boolean page) {
    if (s.length() > 2000 || has(s, "验证码|付款码|代金券领取|还款提醒|待付款|申请退款|退款申请|处理中|失败|还款日|可用额度|红包待领取|付款请求"))
      return null;
    Row r = new Row();
    r.time = time;
    r.origin = app + (page ? "页面" : "通知");
    if (has(s, "退款成功|退款到账|已退款|已退回|退款已到账|退款入账")) r.kind = BACK;
    else if (has(s, "还款成功|成功还款|已还款|自动还款完成|还款已到账")) r.kind = PAY;
    else if (has(s, "先用后付") && has(s, "已下单|下单成功|待扣款|订单已提交") && !has(s, "扣款成功|已扣款")) r.kind = HOLD;
    else if (has(s, "已取消|订单取消") && has(s, "先用后付")) r.kind = VOID;
    else if (has(s, "收款成功|向你付款|向您付款|成功收款|到账提醒")) r.kind = IN;
    else if (!has(s, "支付成功|付款成功|成功支付|成功付款|扣款成功|已付款|已扣款|已支付|支出[：: ]|向.{1,40}付款|你有一笔.+支出"))
      return null;
    Matcher am =
        Pattern.compile(
                "(?:[¥￥]\\s*|(?:金额|实付|付款|支付|扣款|退款|还款|支出)[：:"
                    + " ]+)([0-9,]+(?:\\.\\d{1,2})?)(?![\\d.])|([0-9,]+(?:\\.\\d{1,2})?)\\s*元")
            .matcher(s);
    HashSet<Long> nums = new HashSet<>();
    try {
      while (am.find()) nums.add(cents(am.group(1) == null ? am.group(2) : am.group(1)));
    } catch (Exception ignored) {
      return null;
    }
    if (nums.size() != 1 || (r.amount = nums.iterator().next()) == 0) return null;
    r.shop = pick(s, "(?:收款方|商家名称|商户名称|商家|商户|交易对象|收款商户)[：: ]+([^，,。\\s]{1,40})");
    if (r.shop.isEmpty()) r.shop = pick(s, "向\\s*([^，,。\\s]{1,40}?)\\s*付款");
    r.source = platform(s + " " + app);
    r.channel = app.equals("支付宝") ? "支付宝" : has(s, "微信支付|微信付款") ? "微信支付" : pick(s, "(支付宝)");
    r.fund = funds(s);
    r.cat = category(r.shop + " " + r.source);
    r.ref = pick(s, "(?:支付交易号|交易单号|交易号)[：: ]+([A-Za-z0-9_-]{6,80})");
    r.order = pick(s, "(?:商户单号|订单编号|订单号)[：: ]+([A-Za-z0-9_-]{6,80})");
    if (app.equals("微信") && !has(s, "^(微信支付|微信收款助手|服务通知)\\s") && !page) return null;
    if (app.equals("微信") && !s.startsWith("微信支付 ") && !page) r.review = "请核对通知来源";
    if (has(s, "转账|红包|提现|充值|分期还款|代付|白条还款") || r.kind.equals(BUY) && has(s, "还款|退款"))
      r.review = "请确认交易性质";
    if (page) r.review = "请核对页面信息";
    if (key != null) r.mark(hash(key + "|" + r.kind + "|" + r.amount));
    return r;
  }

  ArrayList<Row> rows = new ArrayList<>();
  HashSet<String> ignored = new HashSet<>();
  long budget;

  Row get(String id) {
    for (Row r : rows) if (r.id.equals(id)) return r;
    return null;
  }

  long refunded(String id) {
    long total = 0;
    for (Row r : rows) if (r.live() && r.kind.equals(BACK) && id.equals(r.link)) total += r.amount;
    return total;
  }

  boolean validRefund(Row r) {
    Row p = get(r.link);
    return p != null && p.live() && p.purchase() && refunded(r.link) + r.amount <= p.amount;
  }

  static boolean same(String a, String b) {
    return !a.isEmpty() && a.equals(b);
  }

  static boolean sameOrder(Row a, Row b) {
    return same(a.order, b.order) && (same(a.source, b.source) || same(a.channel, b.channel));
  }

  // A weak match can suggest review, but never suppress a genuine second purchase.
  String accept(Row b) {
    if (ignored.contains(b.keys)) return "跳过";
    ArrayList<Row> matches = new ArrayList<>(),
        holds = new ArrayList<>(),
        refunds = new ArrayList<>();
    boolean uncertain = false;
    LocalDateTime when = LocalDateTime.parse(b.time, TIME);
    for (Row a : rows) {
      if (a.includes(b.keys)) return "跳过";
      if (a.amount != b.amount && !same(a.ref, b.ref) && !same(a.order, b.order)) continue;
      boolean order = sameOrder(a, b), ref = same(a.ref, b.ref) && same(a.channel, b.channel);
      if (ref && a.kind.equals(b.kind) && !b.kind.equals(BACK)) {
        if (a.amount == b.amount) {
          a.enrich(b);
          return "关联";
        }
        uncertain = true;
      }
      if (!a.live()) continue;
      if (a.kind.equals(BUY)
          && b.kind.equals(HOLD)
          && (order || a.amount == b.amount && same(a.source, b.source))) uncertain = true;
      if (b.kind.equals(BACK) && a.purchase() && order && a.time.compareTo(b.time) <= 0)
        refunds.add(a);
      if (order && a.purchase() && b.kind.equals(BUY) && a.amount != b.amount) uncertain = true;
      if (a.kind.equals(HOLD) && (b.kind.equals(BUY) || b.kind.equals(VOID))) {
        if (order && a.amount == b.amount) holds.add(a);
        else if (a.amount == b.amount && (same(a.source, b.source) || b.source.isEmpty()))
          uncertain = true;
      }
      if (a.amount != b.amount || !a.kind.equals(b.kind)) continue;
      if (b.kind.equals(BACK) && same(a.ref, b.ref) && same(a.channel, b.channel)) uncertain = true;
      if (!a.ref.isEmpty() && !b.ref.isEmpty() && same(a.channel, b.channel) && !ref) continue;
      if (!a.order.isEmpty() && !b.order.isEmpty() && !order && same(a.origin, b.origin)) continue;
      long gap = Math.abs(Duration.between(LocalDateTime.parse(a.time, TIME), when).getSeconds());
      if (gap > 150 && !order) {
        if (!a.settled.isEmpty()
            && Math.abs(Duration.between(LocalDateTime.parse(a.settled, TIME), when).getSeconds())
                <= 150) uncertain = true;
        continue;
      }
      if (!order
          && a.origin.contains(b.origin)
          && b.origin.contains("账单")
          && !b.ref.isEmpty()
          && !a.ref.isEmpty()
          && !ref) continue;
      if (!a.origin.contains(b.origin)
          && b.kind.equals(BUY)
          && ((order && a.ref.isEmpty())
              || (gap <= 60
                  && same(a.shop, b.shop)
                  && same(a.channel, b.channel)
                  && (a.order.isEmpty() || b.order.isEmpty() || order)
                  && (a.origin.contains("账单") || b.origin.contains("账单"))))) matches.add(a);
      else uncertain = true;
    }

    if (b.live() && matches.size() == 1 && holds.isEmpty() && !uncertain) {
      matches.get(0).enrich(b);
      return "关联";
    }
    if (b.live() && holds.size() == 1 && matches.isEmpty() && !uncertain) {
      settle(holds.get(0), b);
      return "关联";
    }
    if (b.kind.equals(BACK)) {
      if (refunds.size() == 1) b.link = refunds.get(0).id;
      if (!validRefund(b)) b.review = "请关联原消费";
    }
    if (b.kind.equals(VOID)) b.review = "请核对取消订单";
    if (uncertain || !matches.isEmpty() || !holds.isEmpty()) b.review = "可能重复或已扣款，请核对";
    rows.add(b);
    return b.live() ? "新增" : "待确认";
  }

  void settle(Row a, Row b) {
    a.kind = b.kind;
    a.settled = b.time;
    a.enrich(b);
    a.review = "";
    if (!b.channel.isEmpty()) a.channel = b.channel;
    if (!b.ref.isEmpty()) a.ref = b.ref;
  }

  static final class Summary {
    long spent, held, regular, week, estimate, remaining, perDay;
    int daysLeft, level;
    String message;
    Map<String, Long> cats = new HashMap<>(),
        sources = new HashMap<>(),
        channels = new HashMap<>(),
        funds = new HashMap<>();
    long[] daily;

    void add(Map<String, Long> m, String k, long v) {
      if (v > 0) m.merge(k.isEmpty() ? "未识别" : k, v, Long::sum);
    }
  }

  Summary summary(YearMonth month, LocalDate today) {
    Summary s = new Summary();
    int days = month.lengthOfMonth();
    boolean current = month.equals(YearMonth.from(today));
    int d = current ? today.getDayOfMonth() : days;
    s.daily = new long[days];
    s.daysLeft = days - d;
    Map<String, Long> refunds = new HashMap<>();
    for (Row r : rows)
      if (r.live() && r.kind.equals(BACK)) refunds.merge(r.link, r.amount, Long::sum);
    for (Row r : rows) {
      if (!r.live()) continue;
      if (r.kind.equals(HOLD)
          && (current
              ? r.time.substring(0, 7).compareTo(month.toString()) <= 0
              : r.time.startsWith(month.toString()))) s.held += r.amount;
      if (!r.purchase() || !r.time.startsWith(month.toString())) continue;
      long net = r.amount - refunds.getOrDefault(r.id, 0L);
      s.spent += net;
      int day = Integer.parseInt(r.time.substring(8, 10));
      s.daily[day - 1] += net;
      if (!r.once) {
        s.regular += net;
        if (day > d - 7 && day <= d) s.week += net;
      }
      s.add(s.cats, r.cat, net);
      s.add(s.sources, r.source, net);
      s.add(s.channels, r.channel, net);
      s.add(s.funds, r.fund, net);
    }
    long used = s.spent + s.held;
    s.remaining = budget - used;
    s.perDay = Math.max(0, s.remaining) / Math.max(1, s.daysLeft);
    double rate = .4 * s.regular / d + .6 * s.week / Math.min(7, d);
    s.estimate = used + Math.round(rate * s.daysLeft);
    if (budget <= 0) s.message = "设置月预算，查看可用额度";
    else if (s.spent > budget) {
      s.level = 4;
      s.message = "已超预算 ¥" + money(s.spent - budget);
    } else if (used > budget) {
      s.level = 3;
      s.message = "待扣后可能超出 ¥" + money(used - budget);
    } else if (d < 5) s.message = "月初观察中，暂不预测";
    else if (s.estimate > budget * 1.05 && rate > s.perDay) {
      s.level = 2;
      s.message = "按近期节奏，月底或超 ¥" + money(s.estimate - budget);
    } else if (used > budget * (d / (double) days + .05) && rate > s.perDay) {
      s.level = 1;
      s.message = "近期花得略快，留意剩余额度";
    } else s.message = "消费节奏平稳";
    return s;
  }
}
