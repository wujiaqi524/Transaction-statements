package cn.flow.book;

import android.content.*;
import android.security.keystore.*;
import android.util.AtomicFile;
import java.io.*;
import java.security.*;
import java.util.concurrent.*;
import javax.crypto.*;

final class Store {
  static final ExecutorService queue = Executors.newSingleThreadExecutor();
  static int revision;

  private static SecretKey key() throws Exception {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    if (ks.containsAlias("flow1")) return (SecretKey) ks.getKey("flow1", null);
    KeyGenerator g = KeyGenerator.getInstance("AES", "AndroidKeyStore");
    g.init(
        new KeyGenParameterSpec.Builder(
                "flow1", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes("GCM")
            .setEncryptionPaddings("NoPadding")
            .build());
    return g.generateKey();
  }

  static AtomicFile file(Context c) {
    return new AtomicFile(new File(c.getNoBackupFilesDir(), "ledger"));
  }

  // All transactions run on queue. A preview can only replace the same revision.
  static Ledger load(Context c) throws Exception {
    AtomicFile file = file(c);
    try {
      byte[] bytes = file.readFully();
      return Vault.decode(Vault.crypt(false, key(), bytes));
    } catch (FileNotFoundException e) {
      if (file.getBaseFile().exists()) throw e;
      return new Ledger();
    }
  }

  static void save(Context c, Ledger book) throws Exception {
    byte[] data = Vault.crypt(true, key(), Vault.encode(book));
    AtomicFile file = file(c);
    FileOutputStream out = file.startWrite();
    try {
      out.write(data);
      file.finishWrite(out);
      revision++;
    } catch (Exception e) {
      file.failWrite(out);
      throw e;
    }
  }

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("options", 0);
  }
}
