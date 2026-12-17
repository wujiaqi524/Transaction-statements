package cn.flow.book;

import static cn.flow.book.Ledger.*;

import java.io.*;
import java.nio.charset.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.zip.*;
import javax.xml.parsers.*;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

final class Bills {
  static final int LIMIT = 16 * 1024 * 1024;
  final List<Row> entries = new ArrayList<>();
  int skipped;
  String channel;

  static byte[] read(InputStream stream) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    int n;
    while ((n = stream.read(buf)) != -1) {
      if (out.size() + n > LIMIT) throw new IOException("文件过大，请分月导入");
      out.write(buf, 0, n);
    }
    return out.toByteArray();
  }

  static class Password extends IOException {}

  static Bills load(byte[] bytes, String password) throws Exception {
    Bills b = new Bills();
    if (bytes.length > 2 && bytes[0] == 'P' && bytes[1] == 'K') {
      byte[] inner = null;
      boolean excel = false;
      try (net.lingala.zip4j.io.inputstream.ZipInputStream in =
          new net.lingala.zip4j.io.inputstream.ZipInputStream(
              new ByteArrayInputStream(bytes), password.toCharArray())) {
        net.lingala.zip4j.model.LocalFileHeader h;
        int count = 0, total = 0;
        while ((h = in.getNextEntry()) != null) {
          String name = h.getFileName().toLowerCase(Locale.ROOT);
          if (++count > 120) throw new IOException("压缩包内文件过多");
          if (name.equals("[content_types].xml") || name.startsWith("xl/")) {
            excel = true;
            break;
          }
          if (h.isEncrypted() && password.isEmpty()) throw new Password();
          byte[] d = read(in);
          total += d.length;
          if (total > LIMIT) throw new IOException("请缩小导入范围");
          if ((name.endsWith(".csv") || name.endsWith(".xlsx")) && !name.contains("__macosx")) {
            if (inner != null) throw new IOException("请单独选择一份账单");
            inner = d;
          }
        }
      } catch (net.lingala.zip4j.exception.ZipException e) {
        if (password.isEmpty()) throw new Password();
        throw new IOException("解压码错误或压缩包损坏", e);
      }
      if (!excel) {
        if (inner == null) throw new IOException("压缩包里没有 CSV 或 XLSX");
        bytes = inner;
      }
    }
    List<List<String>> data =
        bytes.length > 2 && bytes[0] == 'P' && bytes[1] == 'K' ? xlsx(bytes) : csv(bytes);
    b.parseRows(data);
    return b;
  }

  static List<List<String>> csv(byte[] bytes) throws Exception {
    String text = new String(bytes, StandardCharsets.UTF_8);
    if (text.indexOf('\ufffd') >= 0) text = new String(bytes, Charset.forName("GB18030"));
    List<List<String>> result = new ArrayList<>();
    List<String> row = new ArrayList<>();
    boolean quoted = false;
    StringBuilder v = new StringBuilder();
    for (int i = 0; i <= text.length(); i++) {
      char c = i == text.length() ? '\n' : text.charAt(i);
      if (c == '"') {
        if (quoted && i + 1 < text.length() && text.charAt(i + 1) == '"') {
          v.append('"');
          i++;
        } else quoted = !quoted;
      } else if (!quoted && (c == ',' || c == '\n')) {
        row.add(v.toString().trim());
        v.setLength(0);
        if (row.size() > 256 || result.size() > 12000) throw new IOException("请按月分批导入");
        if (c == '\n') {
          result.add(row);
          row = new ArrayList<>();
        }
      } else v.append(c);
    }
    if (quoted) throw new IOException("CSV 引号不完整");
    return result;
  }

  static List<List<String>> xlsx(byte[] bytes) throws Exception {
    Map<String, byte[]> xml = new HashMap<>();
    int total = 0, count = 0;
    try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(bytes))) {
      ZipEntry e;
      while ((e = in.getNextEntry()) != null) {
        byte[] d = read(in);
        total += d.length;
        if (total > LIMIT * 2 || ++count > 150) throw new IOException("表格过大，请按月导入");
        if (e.getName().matches("xl/(sharedStrings|worksheets/sheet1)\\.xml"))
          xml.put(e.getName(), d);
      }
    }
    List<String> strings = new ArrayList<>();
    List<List<String>> rows = new ArrayList<>();
    for (String file : new String[] {"xl/sharedStrings.xml", "xl/worksheets/sheet1.xml"}) {
      byte[] data = xml.get(file);
      if (data == null) continue;
      if (new String(data, StandardCharsets.UTF_8).contains("<!DOCTYPE")
          || new String(data, StandardCharsets.UTF_8).indexOf(0) >= 0)
        throw new IOException("不支持此 XML");
      SAXParserFactory factory = SAXParserFactory.newInstance();
      factory.setNamespaceAware(true);
      factory
          .newSAXParser()
          .parse(
              new ByteArrayInputStream(data),
              new DefaultHandler() {
                List<String> row;
                String type;
                StringBuilder buf = new StringBuilder();
                boolean capture;

                public InputSource resolveEntity(String a, String b) throws SAXException {
                  throw new SAXException();
                }

                public void startElement(String u, String n, String q, Attributes a)
                    throws SAXException {
                  if (n.equals("row")) row = new ArrayList<>();
                  if (n.equals("si") || n.equals("c")) buf.setLength(0);
                  if (n.equals("c")) {
                    type = a.getValue("t");
                    String pos = a.getValue("r");
                    int col = 0;
                    if (pos != null)
                      for (char c : pos.toCharArray()) {
                        if (c < 'A' || c > 'Z') break;
                        col = col * 26 + c - 64;
                        if (col > 256) throw new SAXException();
                      }
                    while (row.size() + 1 < col) row.add("");
                  }
                  if (n.equals("t") || n.equals("v")) capture = true;
                }

                public void characters(char[] c, int start, int len) {
                  if (capture) buf.append(c, start, len);
                }

                public void endElement(String u, String n, String q) throws SAXException {
                  if (n.equals("t") || n.equals("v")) capture = false;
                  if (n.equals("si")) strings.add(buf.toString());
                  if (n.equals("c"))
                    row.add(
                        "s".equals(type)
                            ? strings.get(Integer.parseInt(buf.toString()))
                            : buf.toString());
                  if (n.equals("row")) rows.add(row);
                  if (rows.size() > 12000 || strings.size() > 150000)
                    throw new SAXException("请分月导入");
                }
              });
    }
    return rows;
  }

  final Map<String, Integer> fields = new HashMap<>();

  String field(List<String> row, String... names) {
    for (String key : names) {
      Integer i = fields.get(key);
      if (i != null && i < row.size()) {
        String v = row.get(i).trim().replace("\t", "");
        if (!v.equals("/") && !v.equals("-")) return v;
      }
    }
    return "";
  }

  static String date(String s) {
    if (s.matches("\\d{5}(\\.\\d+)?"))
      return LocalDate.of(1899, 12, 30)
          .atStartOfDay()
          .plusSeconds(Math.round(Double.parseDouble(s) * 86400))
          .format(TIME);
    return LocalDateTime.parse(
            s.replace('/', '-'),
            DateTimeFormatter.ofPattern("uuuu-M-d H:m[:s]").withResolverStyle(ResolverStyle.STRICT))
        .format(TIME);
  }

  void parseRows(List<List<String>> table) throws Exception {
    Map<String, Integer> occurrences = new HashMap<>();
    for (List<String> row : table) {
      if (fields.isEmpty()) {
        String line = String.join("", row);
        if (!line.contains("交易时间") || !line.contains("金额") || !line.contains("收/支")) continue;
        for (int i = 0; i < row.size(); i++)
          fields.put(row.get(i).replaceAll("[\\s\ufeff]", ""), i);
        channel = line.contains("交易单号") || line.contains("当前状态") ? "微信支付" : "支付宝";
        continue;
      }
      if (field(row, "交易时间").isEmpty()) continue;
      try {
        Row r = new Row();
        r.origin = channel + "账单";
        r.channel = channel;
        r.time = date(field(row, "交易时间"));
        r.shop = field(row, "交易对方", "对方名称");
        r.note = field(row, "商品", "商品说明", "商品名称");
        r.fund = field(row, "支付方式", "收/付款方式", "付款方式");
        r.ref = field(row, "交易单号", "交易订单号", "交易号");
        r.order = field(row, "商户单号", "商家订单号", "商户订单号");
        String dir = field(row, "收/支"),
            type = field(row, "交易类型", "交易分类"),
            status = field(row, "当前状态", "交易状态");
        String detail = type + " " + r.shop + " " + r.note;
        r.source = platform(detail);
        r.cat = category(detail);
        r.amount = cents(field(row, "金额(元)", "金额（元）", "金额", "金额(人民币)"));
        if (r.amount == 0 || has(status, "失败|未支付|等待付款|已关闭|交易关闭|撤销|处理中")) {
          skipped++;
          continue;
        }
        if (!dir.equals("支出") && has(type + status + r.note, "退款|退回")) r.kind = BACK;
        else if (has(detail, "花呗.*还款|信用卡还款|白条.*还款|借呗.*还款|还款-花呗")) r.kind = PAY;
        else if (has(type, "手续费|服务费")) r.kind = FEE;
        else if (has(type + r.shop, "转账|红包|提现|零钱充值|理财|余额宝转入")
            || dir.contains("不计")
            || dir.contains("不记")) r.kind = MOVE;
        else if (dir.equals("收入")) r.kind = IN;
        else if (!dir.equals("支出") || has(detail, "还款|代付")) r.review = "请确认交易类型";
        if (dir.equals("支出") && has(status, "退款|已退")) r.review = "原单有退款，请核实原价与退款明细";
        String key = channel + "|" + r.ref + "|" + r.kind;
        if (r.ref.isEmpty() || r.kind.equals(BACK)) {
          key += "|" + r.time + "|" + r.shop + "|" + r.amount + "|" + r.order;
          key += "|" + occurrences.merge(key, 1, Integer::sum);
        }
        r.mark(hash(key));
        entries.add(r);
      } catch (RuntimeException e) {
        skipped++;
      }
    }
    if (entries.isEmpty()) throw new IOException("未找到有效流水，请选微信或支付宝个人对账 CSV / XLSX");
    if (entries.size() > 5000) throw new IOException("请将账单分月导入");
  }
}
