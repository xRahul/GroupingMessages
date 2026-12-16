package in.rahulja.groupingmessages.data.backup;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import in.rahulja.groupingmessages.data.db.AppDatabase;
import in.rahulja.groupingmessages.data.db.CategoryDao;
import in.rahulja.groupingmessages.data.db.ConfigDao;
import in.rahulja.groupingmessages.data.db.DatabaseContract;
import in.rahulja.groupingmessages.data.db.DatabaseHelper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * M7+M8 import-sequence tests: counted copy with bound, plaintext header peek,
 * length-before-password classification, wal_checkpoint abort, temp cleanup.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24})
public class DatabaseBackupImportTest {

  private static final String PROBE_KEY = "backup_probe_key";
  private static final char[] PASS = "correct horse battery staple".toCharArray();

  private Context ctx;

  @Before
  public void setUp() throws Exception {
    ctx = RuntimeEnvironment.getApplication();
    java.lang.reflect.Field f = DatabaseHelper.class.getDeclaredField("sInstance");
    f.setAccessible(true);
    DatabaseHelper inst = (DatabaseHelper) f.get(null);
    if (inst != null) {
      inst.close();
      f.set(null, null);
    }
    AppDatabase.get(ctx);
  }

  // ---------- helpers ----------

  private File liveDb() {
    return ctx.getDatabasePath(DatabaseContract.DATABASE_NAME);
  }

  private void assertLiveProbe(String expected) {
    AppDatabase.get(ctx);
    assertEquals(expected, ConfigDao.getValue(ctx, PROBE_KEY));
  }

  private void assertNoImportTemps() {
    File dir = liveDb().getParentFile();
    File[] files = dir.listFiles();
    assertNotNull(files);
    for (File file : files) {
      assertFalse(
          "Unexpected temp residue: " + file,
          file.getName().contains(".import.tmp")
              || file.getName().contains(".import.plain.tmp")
              || file.getName().endsWith(".tmp"));
    }
  }

  private byte[] exportPlainBytes() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    DatabaseBackup.exportTo(ctx, out);
    AppDatabase.get(ctx);
    return out.toByteArray();
  }

  private byte[] exportEncryptedBytes(char[] pass) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    DatabaseBackup.exportEncryptedTo(ctx, out, pass);
    AppDatabase.get(ctx);
    return out.toByteArray();
  }

  private static String lower(String s) {
    return s == null ? "" : s.toLowerCase(Locale.ROOT);
  }

  private static long pageSizeOf(byte[] dbBytes) {
    int raw = ((dbBytes[16] & 0xFF) << 8) | (dbBytes[17] & 0xFF);
    return raw == 1 ? 65536L : raw;
  }

  private static long pageCountOf(byte[] dbBytes) {
    return ((dbBytes[28] & 0xFFL) << 24)
        | ((dbBytes[29] & 0xFFL) << 16)
        | ((dbBytes[30] & 0xFFL) << 8)
        | (dbBytes[31] & 0xFFL);
  }

  /** Independent legacy GMBK1 builder (1000 iterations, fixed salt/IV). */
  private static byte[] buildLegacyGmbk1(byte[] plain, char[] passphrase) throws Exception {
    byte[] salt = new byte[16];
    byte[] iv = new byte[12];
    for (int i = 0; i < salt.length; i++) {
      salt[i] = (byte) (i + 3);
    }
    for (int i = 0; i < iv.length; i++) {
      iv[i] = (byte) (i + 50);
    }
    int iterations = 1000;
    PBEKeySpec spec = new PBEKeySpec(passphrase, salt, iterations, 256);
    byte[] keyBytes;
    try {
      keyBytes =
          SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    } finally {
      spec.clearPassword();
    }
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(
        Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(128, iv));
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(new byte[] {'G', 'M', 'B', 'K', '1'});
    out.write((iterations >>> 24) & 0xFF);
    out.write((iterations >>> 16) & 0xFF);
    out.write((iterations >>> 8) & 0xFF);
    out.write(iterations & 0xFF);
    out.write(salt);
    out.write(iv);
    out.write(cipher.doFinal(plain));
    return out.toByteArray();
  }

  /** Serves a finite prefix then zero-fill up to {@code totalLimit}, counting served bytes. */
  private static final class FiniteZeroStream extends InputStream {
    private final byte[] prefix;
    private final long totalLimit;
    private long served;

    FiniteZeroStream(byte[] prefix, long totalLimit) {
      this.prefix = prefix;
      this.totalLimit = totalLimit;
    }

    long served() {
      return served;
    }

    @Override
    public int read() {
      byte[] one = new byte[1];
      int n = read(one, 0, 1);
      return n < 0 ? -1 : one[0] & 0xFF;
    }

    @Override
    public int read(byte[] b, int off, int len) {
      if (served >= totalLimit) {
        return -1;
      }
      int n = (int) Math.min(len, totalLimit - served);
      for (int i = 0; i < n; i++) {
        long pos = served + i;
        b[off + i] = pos < prefix.length ? prefix[(int) pos] : 0;
      }
      served += n;
      return n;
    }
  }

  /** Serves {@code limit} bytes then throws a RuntimeException mid-copy. */
  private static final class RuntimeThrowStream extends InputStream {
    private final byte[] data;
    private final int limit;
    private int pos;

    RuntimeThrowStream(byte[] data, int limit) {
      this.data = data;
      this.limit = limit;
    }

    @Override
    public int read() {
      byte[] one = new byte[1];
      int n = read(one, 0, 1);
      return n < 0 ? -1 : one[0] & 0xFF;
    }

    @Override
    public int read(byte[] b, int off, int len) {
      if (pos >= limit) {
        throw new RuntimeException("boom-mid-copy");
      }
      int n = Math.min(len, Math.min(limit - pos, data.length - pos));
      if (n <= 0) {
        throw new RuntimeException("boom-mid-copy");
      }
      System.arraycopy(data, pos, b, off, n);
      pos += n;
      return n;
    }
  }

  /** Runs {@code hook} once when EOF is first reached. */
  private static final class EofHookStream extends InputStream {
    private final InputStream delegate;
    private final Runnable hook;
    private boolean hooked;

    EofHookStream(InputStream delegate, Runnable hook) {
      this.delegate = delegate;
      this.hook = hook;
    }

    @Override
    public int read() throws IOException {
      byte[] one = new byte[1];
      int n = read(one, 0, 1);
      return n < 0 ? -1 : one[0] & 0xFF;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
      int n = delegate.read(b, off, len);
      if (n < 0 && !hooked) {
        hooked = true;
        hook.run();
      }
      return n;
    }

    @Override
    public void close() throws IOException {
      delegate.close();
    }
  }

  private static final String SMS_CREATE_V4 =
      "CREATE TABLE sms (_id INTEGER PRIMARY KEY, date INTEGER, person INTEGER,"
          + " read INTEGER DEFAULT 0, seen INTEGER DEFAULT 0, subject TEXT,"
          + " address TEXT, body TEXT, cleaned_sms TEXT DEFAULT '',"
          + " visibility INTEGER DEFAULT 1, sender_type INTEGER,"
          + " category_id INTEGER, provider_id INTEGER, similar_to INTEGER,"
          + " similarity_score REAL DEFAULT 0.0,"
          + " created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
          + " updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)";

  private File buildStandaloneDbFile(
      String name, boolean walMode, String probeValue, boolean pad22MiB) throws Exception {
    File file = new File(ctx.getExternalFilesDir(null), name);
    if (file.exists()) {
      assertTrue(file.delete());
    }
    try (FileOutputStreamTouch touch = new FileOutputStreamTouch(file)) {
      // empty file is a valid new SQLite database on open
    }
    SQLiteDatabase db =
        SQLiteDatabase.openDatabase(file.getPath(), null, SQLiteDatabase.OPEN_READWRITE);
    if (walMode) {
      try (Cursor pragma = db.rawQuery("PRAGMA journal_mode=WAL", null)) {
        pragma.moveToFirst();
      }
    }
    db.execSQL(
        "CREATE TABLE config (_id INTEGER PRIMARY KEY, name TEXT not null unique,"
            + " value TEXT, created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
            + " updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)");
    db.execSQL(
        "CREATE TABLE category (_id INTEGER PRIMARY KEY, name TEXT, color TEXT,"
            + " visibility INTEGER DEFAULT 1,"
            + " created_at DATETIME DEFAULT CURRENT_TIMESTAMP,"
            + " updated_at DATETIME DEFAULT CURRENT_TIMESTAMP)");
    db.execSQL(SMS_CREATE_V4);
    db.execSQL(
        "INSERT INTO category (_id, name, color, visibility)" + " VALUES (1, 'Unknown', '-1', 1)");
    db.execSQL(
        "INSERT INTO config (name, value) VALUES (?, ?)", new Object[] {PROBE_KEY, probeValue});
    if (pad22MiB) {
      db.execSQL("CREATE TABLE pad (x BLOB)");
      db.execSQL("INSERT INTO pad VALUES (zeroblob(23068672))");
    }
    db.setVersion(DatabaseContract.DATABASE_VERSION);
    if (walMode) {
      db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).close();
    }
    db.close();
    return file;
  }

  private static final class FileOutputStreamTouch implements AutoCloseable {
    private final java.io.FileOutputStream out;

    FileOutputStreamTouch(File file) throws IOException {
      this.out = new java.io.FileOutputStream(file);
    }

    @Override
    public void close() throws IOException {
      out.close();
    }
  }

  // ---------- tests ----------

  @Test
  public void encryptedRoundTripRestoresData() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "original");
    byte[] encrypted = exportEncryptedBytes(PASS);
    ConfigDao.put(ctx, PROBE_KEY, "mutated");
    DatabaseBackup.importFrom(ctx, new ByteArrayInputStream(encrypted), PASS);
    assertLiveProbe("original");
    assertNoImportTemps();
  }

  @Test
  public void truncatedVnextClassifiedTruncatedDistinctFromWrongPassphrase() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "live");
    byte[] encrypted = exportEncryptedBytes(PASS);
    byte[] truncated = Arrays.copyOf(encrypted, encrypted.length - 10);
    try {
      DatabaseBackup.importFrom(ctx, new ByteArrayInputStream(truncated), PASS);
      fail("truncated v-next backup should be rejected");
    } catch (IOException expected) {
      String message = lower(expected.getMessage());
      assertTrue(message, message.contains("truncated"));
      assertFalse(message, message.contains("wrong passphrase"));
    }
    assertLiveProbe("live");
    assertNoImportTemps();
  }

  @Test
  public void wrongPassphraseVnextMessageDistinctFromTruncated() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "live");
    byte[] encrypted = exportEncryptedBytes(PASS);
    try {
      DatabaseBackup.importFrom(
          ctx, new ByteArrayInputStream(encrypted), "wrong passphrase".toCharArray());
      fail("wrong passphrase should be rejected");
    } catch (IOException expected) {
      String message = lower(expected.getMessage());
      assertTrue(message, message.contains("wrong passphrase"));
      assertFalse(message, message.contains("truncated"));
    }
    assertLiveProbe("live");
    assertNoImportTemps();
  }

  @Test
  public void encryptedWithoutPassphraseAbortsNeverPlaintext() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "live");
    byte[] encrypted = exportEncryptedBytes(PASS);
    try {
      DatabaseBackup.importFrom(ctx, new ByteArrayInputStream(encrypted), null);
      fail("encrypted backup without passphrase should abort");
    } catch (IOException expected) {
      assertTrue(lower(expected.getMessage()), lower(expected.getMessage()).contains("passphrase"));
    }
    assertLiveProbe("live");
    assertNoImportTemps();
  }

  @Test
  public void legacyTruncatedFixtureUsesTruncatedOrCorruptWording() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "live");
    byte[] plain = exportPlainBytes();
    byte[] legacy = buildLegacyGmbk1(plain, PASS);
    byte[] truncated = Arrays.copyOf(legacy, legacy.length - 20);
    try {
      DatabaseBackup.importFrom(ctx, new ByteArrayInputStream(truncated), PASS);
      fail("truncated legacy backup should be rejected");
    } catch (IOException expected) {
      String message = lower(expected.getMessage());
      assertTrue(message, message.contains("truncated or corrupt"));
    }
    assertLiveProbe("live");
    assertNoImportTemps();
  }

  @Test
  public void legacyScratchHeaderMismatchRejectedPreInstall() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "live");
    byte[] garbage =
        buildLegacyGmbk1(
            "this is not a sqlite database at all, padded out".getBytes(StandardCharsets.UTF_8),
            PASS);
    try {
      DatabaseBackup.importFrom(ctx, new ByteArrayInputStream(garbage), PASS);
      fail("decrypted scratch with bad header should be rejected pre-install");
    } catch (IOException expected) {
      String message = lower(expected.getMessage());
      assertTrue(message, message.startsWith("decrypted backup header"));
    }
    assertLiveProbe("live");
    assertNoImportTemps();
  }

  @Test
  public void runtimeExceptionMidCopyLeavesZeroSiblingTemps() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "live");
    byte[] plain = exportPlainBytes();
    try {
      DatabaseBackup.importFrom(ctx, new RuntimeThrowStream(plain, 200), null);
      fail("runtime stream failure should propagate");
    } catch (RuntimeException expected) {
      assertEquals("boom-mid-copy", expected.getMessage());
    }
    assertLiveProbe("live");
    assertNoImportTemps();
  }

  @Test
  public void oversizedCountedStreamAbortsMidCopyAndDeletesTemp() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "live");
    byte[] plain = exportPlainBytes();
    long liveBytes = liveDb().isFile() ? liveDb().length() : 0L;
    long declared = pageSizeOf(plain) * pageCountOf(plain);
    long bound = Math.max(4 * liveBytes + 16L * 1024 * 1024, declared);
    long totalOffered = 20L * 1024 * 1024;
    FiniteZeroStream stream = new FiniteZeroStream(plain, totalOffered);
    try {
      DatabaseBackup.importFrom(ctx, stream, null);
      fail("oversized stream should abort mid-copy");
    } catch (IOException expected) {
      assertTrue(lower(expected.getMessage()), lower(expected.getMessage()).contains("exceed"));
    }
    assertTrue(
        "served " + stream.served() + " must stop near bound " + bound,
        stream.served() <= bound + 1024 * 1024);
    assertLiveProbe("live");
    assertNoImportTemps();
  }

  @Test
  public void invalidPlaintextHeaderPeekAbortsPreBulk() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "live");
    byte[] garbage = new byte[1024 * 1024];
    Arrays.fill(garbage, (byte) 'x');
    FiniteZeroStream garbageStream = new FiniteZeroStream(garbage, garbage.length);
    try {
      DatabaseBackup.importFrom(ctx, garbageStream, null);
      fail("garbage plaintext header should abort at peek");
    } catch (IOException expected) {
      // aborted at peek
    }
    assertTrue(
        "served " + garbageStream.served() + " must stop at 100-byte peek",
        garbageStream.served() <= 100);
    assertLiveProbe("live");
    assertNoImportTemps();

    // Valid magic but invalid page-size field (3 is not a power of two).
    byte[] plain = exportPlainBytes();
    byte[] badPage = Arrays.copyOf(plain, 100);
    badPage[16] = 0;
    badPage[17] = 3;
    byte[] offered = new byte[1024 * 1024];
    System.arraycopy(badPage, 0, offered, 0, badPage.length);
    FiniteZeroStream badPageStream = new FiniteZeroStream(offered, offered.length);
    try {
      DatabaseBackup.importFrom(ctx, badPageStream, null);
      fail("invalid page-size in peek should abort");
    } catch (IOException expected) {
      // aborted at peek
    }
    assertTrue(
        "served " + badPageStream.served() + " must stop at 100-byte peek",
        badPageStream.served() <= 100);
    assertLiveProbe("live");
    assertNoImportTemps();
  }

  @Test
  public void busyWalCheckpointAbortsLeavesLiveUntouchedAndRetryable() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "live");
    File walFile = buildStandaloneDbFile("wal-candidate.db", true, "candidate", false);
    byte[] walBytes = Files.readAllBytes(walFile.toPath());
    File candidate = new File(liveDb().getPath() + ".import.tmp");
    SQLiteDatabase[] holderDb = new SQLiteDatabase[1];
    Runnable holdReader =
        () -> {
          SQLiteDatabase db =
              SQLiteDatabase.openDatabase(candidate.getPath(), null, SQLiteDatabase.OPEN_READWRITE);
          db.execSQL("BEGIN EXCLUSIVE");
          db.execSQL("INSERT INTO config (name, value) VALUES ('hook_lock', '1')");
          holderDb[0] = db;
        };
    try {
      DatabaseBackup.importFrom(
          ctx, new EofHookStream(new ByteArrayInputStream(walBytes), holdReader), null);
      fail("busy wal_checkpoint should abort the install");
    } catch (IOException expected) {
      // Locked candidate aborts pre-install at whichever gate hits the lock
      // first (readonly validate or wal_checkpoint); checkpoint-busy itself
      // is pinned by checkpointCandidateBusyAbortsThenSucceedsAfterReaderRelease.
      String message = lower(expected.getMessage());
      assertTrue(
          message,
          message.contains("busy")
              || message.contains("wal_checkpoint")
              || message.contains("valid sqlite"));
    } finally {
      if (holderDb[0] != null) {
        try {
          holderDb[0].execSQL("END");
        } catch (RuntimeException ignored) {
          // Rollback on close is fine for releasing the lock.
        }
        holderDb[0].close();
      }
    }
    assertLiveProbe("live");
    assertNoImportTemps();

    // Retryable: with the reader gone the same candidate installs cleanly.
    DatabaseBackup.importFrom(ctx, new ByteArrayInputStream(walBytes), null);
    assertLiveProbe("candidate");
    assertNoImportTemps();
  }

  @Test
  public void freshInstallLargeLegacyPassesFreeSpaceGuard() throws Exception {
    File large = buildStandaloneDbFile("large-legacy.db", false, "large-probe", true);
    assertTrue(
        "fixture must exceed the 16MiB base bound: " + large.length(),
        large.length() > 16L * 1024 * 1024);
    // Fresh install: no live database file at all.
    AppDatabase.close(ctx);
    assertTrue(liveDb().delete());
    try (FileInputStream in = new FileInputStream(large)) {
      DatabaseBackup.importFrom(ctx, in, null);
    }
    AppDatabase.get(ctx);
    assertNotNull(CategoryDao.getById(ctx, 1));
    assertEquals("large-probe", ConfigDao.getValue(ctx, PROBE_KEY));
    assertNoImportTemps();
  }

  @Test
  public void cleanupFailureAfterInstallDoesNotThrowAndRemovesOtherTemp() throws Exception {
    File dir = liveDb().getParentFile();
    File container = new File(dir, "cleanup-case.import.tmp");
    File plainAsDir = new File(liveDb().getPath() + ".import.plain.tmp");
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(container)) {
      out.write(new byte[] {1, 2, 3});
    }
    assertTrue(plainAsDir.mkdir());
    File child = new File(plainAsDir, "child");
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(child)) {
      out.write(new byte[] {9});
    }
    try {
      // Post-rename cleanup failure (undeletable plain temp) must never turn a
      // successful install into a reported failure.
      DatabaseBackup.cleanupImportTemps(container, plainAsDir);
      assertFalse(container.exists());
    } finally {
      //noinspection ResultOfMethodCallIgnored
      child.delete();
      //noinspection ResultOfMethodCallIgnored
      plainAsDir.delete();
    }
    assertNoImportTemps();
  }

  @Test
  public void checkpointCandidateBusyAbortsThenSucceedsAfterReaderRelease() throws Exception {
    File walFile = buildStandaloneDbFile("wal-checkpoint.db", true, "candidate", false);
    SQLiteDatabase reader =
        SQLiteDatabase.openDatabase(walFile.getPath(), null, SQLiteDatabase.OPEN_READWRITE);
    reader.execSQL("BEGIN EXCLUSIVE");
    reader.execSQL("INSERT INTO config (name, value) VALUES ('hook_lock', '1')");
    try {
      DatabaseBackup.checkpointCandidate(walFile);
      fail("checkpoint on a busy WAL candidate should abort");
    } catch (IOException expected) {
      String message = lower(expected.getMessage());
      assertTrue(message, message.contains("busy") || message.contains("wal_checkpoint"));
    } finally {
      try {
        reader.execSQL("END");
      } catch (RuntimeException ignored) {
        // Rollback on close is fine for releasing the lock.
      }
      reader.close();
    }
    DatabaseBackup.checkpointCandidate(walFile); // retryable: succeeds once reader is gone
  }

  @Test
  public void startupSweepRemovesOrphanImportTemps() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "live");
    File container = new File(liveDb().getPath() + ".import.tmp");
    File plain = new File(liveDb().getPath() + ".import.plain.tmp");
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(container)) {
      out.write(new byte[] {1});
    }
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(plain)) {
      out.write(new byte[] {2});
    }
    DatabaseBackup.sweepImportOrphans(ctx);
    assertFalse(container.exists());
    assertFalse(plain.exists());
    assertLiveProbe("live");
  }

  // Blocks mid-copy (after serving >=200 bytes in small reads) until released.
  private static final class BlockingStream extends InputStream {
    private final ByteArrayInputStream delegate;
    private long served;
    private boolean blockedOnce;
    final java.util.concurrent.CountDownLatch blocked = new java.util.concurrent.CountDownLatch(1);
    final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);

    BlockingStream(byte[] data) {
      delegate = new ByteArrayInputStream(data);
    }

    @Override
    public int read() throws IOException {
      byte[] one = new byte[1];
      int n = read(one, 0, 1);
      return n < 0 ? -1 : one[0] & 0xFF;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
      if (served >= 200 && !blockedOnce) {
        blockedOnce = true;
        blocked.countDown();
        try {
          release.await(30, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IOException(e);
        }
      }
      int n = delegate.read(b, off, Math.min(len, 64));
      if (n > 0) {
        served += n;
      }
      return n;
    }
  }

  // I2: a concurrent cold-start first AppDatabase.get() must not sweep the
  // import temp files while the counted copy is still writing them.
  @Test
  public void concurrentColdStartOpenDoesNotSweepInFlightImport() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "imported-value");
    byte[] plain = exportPlainBytes();
    ConfigDao.put(ctx, PROBE_KEY, "live");
    java.lang.reflect.Field swept = AppDatabase.class.getDeclaredField("importOrphanSweepDone");
    swept.setAccessible(true);
    swept.setBoolean(null, false);

    BlockingStream stream = new BlockingStream(plain);
    java.util.concurrent.atomic.AtomicReference<Throwable> importError =
        new java.util.concurrent.atomic.AtomicReference<>();
    Thread importer =
        new Thread(() -> {
          try {
            DatabaseBackup.importFrom(ctx, stream, null);
          } catch (Throwable t) {
            importError.set(t);
          }
        });
    importer.start();
    assertTrue(
        "import copy should reach its blocking read",
        stream.blocked.await(10, java.util.concurrent.TimeUnit.SECONDS));

    java.util.concurrent.CountDownLatch getterDone = new java.util.concurrent.CountDownLatch(1);
    Thread getter =
        new Thread(() -> {
          try {
            AppDatabase.get(ctx);
          } catch (Throwable ignored) {
            // completion, not the getter result, is what the release below waits on
          } finally {
            getterDone.countDown();
          }
        });
    getter.start();
    // Old behavior: the getter's first-open sweep deletes the in-flight temp
    // and finishes promptly. Fixed behavior: it waits for the import lock.
    getterDone.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
    stream.release.countDown();
    importer.join(20000);
    getter.join(20000);
    assertFalse("import thread must finish", importer.isAlive());
    assertEquals(
        "concurrent cold-start open must not lose the in-flight import: " + importError.get(),
        null,
        importError.get());
    assertLiveProbe("imported-value");
    assertNoImportTemps();
  }

  // I3: after the rename installs the candidate, a reopen failure must be
  // reported as installed-but-could-not-open, never as a generic import
  // failure (which would invite re-importing over a good install).
  @Test
  public void reopenFailureAfterInstallReportsInstalledButCouldNotOpen() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "imported-value");
    byte[] plain = exportPlainBytes();
    ConfigDao.put(ctx, PROBE_KEY, "live");
    try (org.mockito.MockedStatic<AppDatabase> mocked =
        org.mockito.Mockito.mockStatic(AppDatabase.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
      mocked
          .when(() -> AppDatabase.get(org.mockito.ArgumentMatchers.any()))
          .thenThrow(new android.database.sqlite.SQLiteException("reopen boom"));
      try {
        DatabaseBackup.importFrom(ctx, new ByteArrayInputStream(plain), null);
        fail("reopen failure after install should surface distinctly");
      } catch (IOException e) {
        String message = lower(e.getMessage());
        assertTrue(message, message.contains("installed"));
        assertTrue(message, message.contains("could not") && message.contains("open"));
        assertFalse(message, message.contains("import failed"));
      } catch (RuntimeException e) {
        fail("reopen failure must not escape as a generic runtime failure: " + e);
      }
    }
    // The candidate really was installed despite the reopen failure.
    assertLiveProbe("imported-value");
    assertNoImportTemps();
  }

  @Test
  public void appDatabaseOpenSweepsOrphanImportTemps() throws Exception {
    java.lang.reflect.Field swept = AppDatabase.class.getDeclaredField("importOrphanSweepDone");
    swept.setAccessible(true);
    swept.setBoolean(null, false);
    File container = new File(liveDb().getPath() + ".import.tmp");
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(container)) {
      out.write(new byte[] {1});
    }
    AppDatabase.get(ctx);
    assertFalse("AppDatabase open should sweep orphan import temps", container.exists());
  }

  @Test
  public void freeSpaceSnapshotThresholdAbortsMidCopy() throws Exception {
    ConfigDao.put(ctx, PROBE_KEY, "live");
    byte[] plain = exportPlainBytes();
    java.util.concurrent.atomic.AtomicInteger probeCalls =
        new java.util.concurrent.atomic.AtomicInteger();
    DatabaseBackup.usableSpaceProbe =
        () -> probeCalls.getAndIncrement() == 0 ? 100L * 1024 * 1024 : 0L;
    try {
      DatabaseBackup.importFrom(ctx, new ByteArrayInputStream(plain), null);
      fail("dropping below the snapshot free-space threshold should abort mid-copy");
    } catch (IOException expected) {
      assertTrue(lower(expected.getMessage()), lower(expected.getMessage()).contains("free space"));
    } finally {
      DatabaseBackup.usableSpaceProbe = null;
    }
    assertLiveProbe("live");
    assertNoImportTemps();
  }
}
