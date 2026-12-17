package cn.flow.book;

import static cn.flow.book.Ledger.*;

import java.io.*;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

final class Vault {
  static byte[] encode(Ledger book) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    DataOutputStream out = new DataOutputStream(bytes);
    out.writeUTF("FLOW01");
    out.writeLong(book.budget);
    out.writeInt(book.ignored.size());
    for (String key : book.ignored) out.writeUTF(key);
    out.writeInt(book.rows.size());
    for (Row r : book.rows) {
      for (String field :
          new String[] {
            r.id, r.time, r.kind, r.shop, r.source, r.channel, r.fund, r.cat, r.origin, r.ref,
            r.order, r.link, r.review, r.note, r.keys, r.settled
          }) out.writeUTF(field);
      out.writeLong(r.amount);
      out.writeBoolean(r.once);
    }
    return bytes.toByteArray();
  }

  static Ledger decode(byte[] data) throws IOException {
    DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
    if (!in.readUTF().equals("FLOW01")) throw new IOException("不兼容的账本版本");
    Ledger book = new Ledger();
    book.budget = in.readLong();
    for (int i = in.readInt(); i > 0; i--) book.ignored.add(in.readUTF());
    for (int i = in.readInt(); i > 0; i--) {
      Row r = new Row();
      r.id = in.readUTF();
      r.time = in.readUTF();
      r.kind = in.readUTF();
      r.shop = in.readUTF();
      r.source = in.readUTF();
      r.channel = in.readUTF();
      r.fund = in.readUTF();
      r.cat = in.readUTF();
      r.origin = in.readUTF();
      r.ref = in.readUTF();
      r.order = in.readUTF();
      r.link = in.readUTF();
      r.review = in.readUTF();
      r.note = in.readUTF();
      r.keys = in.readUTF();
      r.settled = in.readUTF();
      r.amount = in.readLong();
      r.once = in.readBoolean();
      book.rows.add(r);
    }
    if (in.available() != 0) throw new IOException("账本不完整");
    return book;
  }

  static byte[] crypt(boolean seal, Key key, byte[] data) throws Exception {
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    if (!seal) {
      c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, data, 0, 12));
      return c.doFinal(data, 12, data.length - 12);
    }
    c.init(Cipher.ENCRYPT_MODE, key);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(c.getIV());
    out.write(c.doFinal(data));
    return out.toByteArray();
  }

  static byte[] backup(boolean seal, String pass, byte[] data) throws Exception {
    if (pass.length() < 8) throw new IllegalArgumentException("备份密码至少 8 位");
    byte[] salt = new byte[16];
    if (seal) new SecureRandom().nextBytes(salt);
    else System.arraycopy(data, 0, salt, 0, 16);
    PBEKeySpec spec = new PBEKeySpec(pass.toCharArray(), salt, 210000, 256);
    Key key =
        new SecretKeySpec(
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(),
            "AES");
    spec.clearPassword();
    if (!seal) return crypt(false, key, Arrays.copyOfRange(data, 16, data.length));
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(salt);
    out.write(crypt(true, key, data));
    return out.toByteArray();
  }
}
