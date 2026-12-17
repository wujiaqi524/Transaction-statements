package cn.flow.book;

import static cn.flow.book.Ledger.*;

import java.io.*;
import java.nio.charset.*;
import java.time.*;
import java.util.*;
import java.util.zip.*;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.EncryptionMethod;

public class Tests {
  static String t = "2026-12-17 12:30:00";

  static Row row(String kind, long cents, String shop) {
    Row a = new Row();
    a.time = t;
    a.kind = kind;
    a.amount = cents;
    a.shop = shop;
    return a;
  }

  static String bill =
      "账单明细\n交易时间,交易分类,交易对方,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号\n"
          + t
          + ",餐饮美食,美团,\"午餐,咖啡\",支出,39.90,花呗,交易成功,123456789,1\n"
          + t
          + ",金融,花呗,花呗还款,支出,39.90,银行卡,交易成功,123456788,2\n";

  static void xlsx() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(out)) {
      zip.putNextEntry(new ZipEntry("xl/sharedStrings.xml"));
      zip.write("<sst><si><t>交易时间</t></si></sst>".getBytes("UTF-8"));
      zip.closeEntry();
      zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
      zip.write(
          ("<sheet><row><c"
               + " t='s'><v>0</v></c><c><v>交易单号</v></c><c><v>金额(元)</v></c><c><v>收/支</v></c></row><row><c><v>46000.5</v></c><c"
               + " r='C2'><v>¥19.98</v></c><c><v>支出</v></c></row></sheet>")
              .getBytes("UTF-8"));
      zip.closeEntry();
    }
    Row a = Bills.load(out.toByteArray(), "").entries.get(0);
    assert a.channel.equals("微信支付") && a.amount == 1998 && a.time.endsWith("12:00:00");
  }

  static void encrypted() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (net.lingala.zip4j.io.outputstream.ZipOutputStream zip =
        new net.lingala.zip4j.io.outputstream.ZipOutputStream(out, "123456".toCharArray())) {
      ZipParameters p = new ZipParameters();
      p.setEncryptFiles(true);
      p.setEncryptionMethod(EncryptionMethod.AES);
      p.setFileNameInZip("支付宝.csv");
      zip.putNextEntry(p);
      zip.write(bill.getBytes("GB18030"));
      zip.closeEntry();
    }
    try {
      Bills.load(out.toByteArray(), "");
      throw new AssertionError();
    } catch (Bills.Password expected) {
    }
    assert Bills.load(out.toByteArray(), "123456").entries.size() == 2;
  }

  public static void main(String[] args) throws Exception {
    xlsx();
    encrypted();
    Ledger wechat = new Ledger();
    String wx =
        "交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注\n"
            + t
            + ",商户消费,便利店,水,支出,¥3.00,零钱,支付成功,123456789,987654321,/\n"
            + t
            + ",商户消费,便利店,水,支出,¥3.00,零钱,支付成功,123456780,987654320,/\n";
    for (Row entry : Bills.load(wx.getBytes("UTF-8"), "").entries)
      assert wechat.accept(entry).equals("新增");
    assert wechat.summary(YearMonth.of(2026, 12), LocalDate.of(2026, 12, 17)).spent == 600;
    Ledger canceled = new Ledger();
    canceled.accept(parse("拼多多", "先用后付 下单成功 ¥200 订单号：456789", t, "a", false));
    assert canceled.accept(parse("拼多多", "先用后付 订单取消 ¥200 订单号：456789", t, "b", false)).equals("关联");
    assert canceled.rows.size() == 1 && canceled.rows.get(0).kind.equals(VOID);
    assert parse("支付宝", "自动还款成功 89.00元 花呗", t, "c", false).kind.equals(PAY);
    assert parse("支付宝", "退款申请 89.00元", t, "x", false) == null;
    Ledger l = new Ledger();
    Row r = parse("支付宝", "支付宝 支付成功 ¥39.90 商家：美团 支付方式：花呗", t, "p", false);
    assert r.amount == 3990 && r.source.equals("美团") && r.fund.equals("花呗");
    assert parse("微信", "朋友 支付成功 39.90元", t, "q", false) == null;
    assert parse("微信", "微信支付 支付成功 39.90元 优惠1元", t, "q", false) == null;
    assert parse("微信", "微信支付 向便利店付款 6元", t, "q", false).shop.equals("便利店");
    assert l.accept(r).equals("新增");
    Bills data = Bills.load(bill.getBytes("UTF-8"), "");
    assert data.entries.get(1).kind.equals(PAY);
    assert l.accept(data.entries.get(0)).equals("关联");
    for (Row b : data.entries) l.accept(b);
    for (Row b : data.entries) assert l.accept(b).equals("跳过");
    assert l.rows.size() == 2;
    YearMonth m = YearMonth.of(2026, 12);
    LocalDate day = m.atDay(17);
    assert l.summary(m, day).spent == 3990;
    Row refund = row(BACK, 1000, "美团");
    refund.time = "2027-01-01 12:00:00";
    refund.order = "1";
    refund.channel = "支付宝";
    l.accept(refund);
    assert refund.live() && l.summary(m, day).spent == 2990;
    assert l.summary(m.plusMonths(1), day).spent == 0;
    Row over = row(BACK, 3090, "美团");
    over.link = r.id;
    assert !l.validRefund(over);
    Row hold = parse("拼多多", "先用后付 已下单 100元 订单号：1234567", t, "h", false);
    l.accept(hold);
    assert l.summary(m, day).held == 10000;
    Row done = parse("微信", "微信支付 拼多多 扣款成功 100元 订单号：1234567", t, "d", false);
    l.accept(done);
    assert l.summary(m, day).held == 0 && l.summary(m, day).spent == 12990;
    Row next = row(BUY, 10000, "");
    l.accept(next);
    assert !next.live() && l.rows.contains(next);
    l.budget = 11000;
    assert l.summary(m, day).level == 4;
    l.budget = 20000;
    assert l.summary(m, day).level == 2;
    hold.once = true;
    assert l.summary(m, day).level < 2;
    byte[] sealed = Vault.backup(true, "abcdefgh", Vault.encode(l));
    Ledger restored = Vault.decode(Vault.backup(false, "abcdefgh", sealed));
    assert restored.budget == l.budget && restored.summary(m, day).spent == 12990;
    sealed[30] ^= 1;
    try {
      Vault.backup(false, "abcdefgh", sealed);
      throw new AssertionError();
    } catch (javax.crypto.BadPaddingException expected) {
    }
    System.out.println(
        "OK: notification, CSV/GB18030, XLSX, encrypted ZIP, deduplication, repayment, partial"
            + " refund, hold, budget, authenticated backup");
  }
}
