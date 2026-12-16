package in.rahulja.groupingmessages.data.backup;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Versioned encrypted container for database backups.
 *
 * <p>v-next format ({@code "GMBK2"}): a big-endian iteration count, an 8-byte big-endian total
 * container length, a 16-byte salt, a 12-byte GCM IV, then AES-256-GCM ciphertext and tag. The full
 * 45-byte header — including the total-length field — is supplied to GCM as additional
 * authenticated data, so tampering with the declared length fails authentication. On decrypt the
 * declared total length is verified against the actual stream length before any password
 * derivation, so truncation is classified distinctly from a wrong passphrase.
 *
 * <p>Legacy format ({@code "GMBK1"}, import only): magic, iteration count, salt, IV, ciphertext+tag
 * with no length field and no AAD. The passphrase is never stored. Plaintext SQLite files are still
 * accepted by the import path for backward compatibility; this class only handles the encrypted
 * forms.
 */
public final class BackupCrypto {

  private static final byte[] MAGIC_V1 = {'G', 'M', 'B', 'K', '1'};
  private static final byte[] MAGIC_V2 = {'G', 'M', 'B', 'K', '2'};
  private static final int SALT_LENGTH = 16;
  private static final int IV_LENGTH = 12;
  private static final int ITERATIONS = 600_000;
  private static final int MAX_ITERATIONS = 1_000_000;
  private static final int KEY_BITS = 256;
  private static final int TAG_BITS = 128;
  private static final int TAG_BYTES = TAG_BITS / 8;
  private static final String TRANSFORMATION = "AES/GCM/NoPadding";
  private static final String KEY_ALGORITHM = "PBKDF2WithHmacSHA256";

  /** v2 header: magic(5) + iterations(4) + total length(8) + salt(16) + IV(12). */
  static final int V2_HEADER_LENGTH = 5 + 4 + 8 + SALT_LENGTH + IV_LENGTH;

  /** Offset of the big-endian total-length field inside the v2 header. */
  static final int V2_TOTAL_LENGTH_OFFSET = 5 + 4;

  /** Container ended before its declared total length (distinct from wrong passphrase). */
  public static final class TruncatedBackupException extends IOException {
    public TruncatedBackupException(String message) {
      super(message);
    }
  }

  private BackupCrypto() {}

  /**
   * Returns true when the stream starts with a known encrypted-container magic (legacy GMBK1 or
   * v-next GMBK2). The stream is advanced; reopen it before calling {@link #decrypt}.
   */
  public static boolean isEncrypted(InputStream in) throws IOException {
    byte[] header = new byte[MAGIC_V2.length];
    int offset = 0;
    while (offset < header.length) {
      int read = in.read(header, offset, header.length - offset);
      if (read < 0) {
        break;
      }
      offset += read;
    }
    return offset == MAGIC_V2.length
        && (Arrays.equals(header, MAGIC_V1) || Arrays.equals(header, MAGIC_V2));
  }

  public static void encrypt(InputStream plain, OutputStream out, char[] passphrase)
      throws IOException, GeneralSecurityException {
    sweepStalePlainSpools();
    // The total length must be written (and authenticated) before the
    // ciphertext, so spool the plaintext first to learn its length.
    File spool = File.createTempFile("gmbk-plain", ".tmp");
    try {
      long plainLength;
      try (FileOutputStream spoolOut = new FileOutputStream(spool)) {
        plainLength = copy(plain, spoolOut);
      }
      byte[] salt = randomBytes(SALT_LENGTH);
      byte[] iv = randomBytes(IV_LENGTH);
      long totalLength = V2_HEADER_LENGTH + plainLength + TAG_BYTES;
      byte[] header = buildV2Header(ITERATIONS, totalLength, salt, iv);
      out.write(header);

      Cipher cipher = Cipher.getInstance(TRANSFORMATION);
      cipher.init(
          Cipher.ENCRYPT_MODE,
          deriveKey(passphrase, salt, ITERATIONS),
          new GCMParameterSpec(TAG_BITS, iv));
      cipher.updateAAD(header);
      try (FileInputStream spoolIn = new FileInputStream(spool)) {
        writeCipher(cipher, spoolIn, out);
      }
    } finally {
      deleteQuietly(spool);
    }
  }

  public static void decrypt(InputStream in, OutputStream out, char[] passphrase)
      throws IOException, GeneralSecurityException {
    byte[] magic = new byte[MAGIC_V2.length];
    readFully(in, magic);
    if (Arrays.equals(magic, MAGIC_V1)) {
      decryptLegacy(in, out, passphrase);
      return;
    }
    if (!Arrays.equals(magic, MAGIC_V2)) {
      throw new IOException("Not an encrypted Grouping Messages backup");
    }
    byte[] header = new byte[V2_HEADER_LENGTH];
    System.arraycopy(magic, 0, header, 0, magic.length);
    readFully(in, header, magic.length, header.length - magic.length);
    int iterations = readBe32(header, 5);
    if (iterations <= 0 || iterations > MAX_ITERATIONS) {
      throw new IOException("Unsupported backup KDF iteration count");
    }
    long totalLength = readBe64(header, V2_TOTAL_LENGTH_OFFSET);
    if (totalLength < V2_HEADER_LENGTH + TAG_BYTES) {
      throw new TruncatedBackupException(
          "Encrypted backup is truncated or corrupt: invalid total length " + totalLength);
    }
    byte[] salt = Arrays.copyOfRange(header, 17, 17 + SALT_LENGTH);
    byte[] iv = Arrays.copyOfRange(header, 17 + SALT_LENGTH, V2_HEADER_LENGTH);

    // Length-before-password: spool and count the ciphertext, and classify any
    // length mismatch before deriving a key from the passphrase.
    File spool = File.createTempFile("gmbk-cipher", ".tmp");
    try {
      long cipherLength;
      try (FileOutputStream spoolOut = new FileOutputStream(spool)) {
        cipherLength = copy(in, spoolOut);
      }
      long actualLength = V2_HEADER_LENGTH + cipherLength;
      if (actualLength < totalLength) {
        throw new TruncatedBackupException(
            "Encrypted backup is truncated: expected "
                + totalLength
                + " bytes but got "
                + actualLength);
      }
      if (actualLength > totalLength) {
        throw new IOException(
            "Encrypted backup corrupt: "
                + (actualLength - totalLength)
                + " trailing bytes beyond declared total length");
      }
      Cipher cipher = Cipher.getInstance(TRANSFORMATION);
      cipher.init(
          Cipher.DECRYPT_MODE,
          deriveKey(passphrase, salt, iterations),
          new GCMParameterSpec(TAG_BITS, iv));
      cipher.updateAAD(header);
      try (FileInputStream spoolIn = new FileInputStream(spool)) {
        writeCipher(cipher, spoolIn, out);
      }
    } finally {
      deleteQuietly(spool);
    }
  }

  private static void decryptLegacy(InputStream in, OutputStream out, char[] passphrase)
      throws IOException, GeneralSecurityException {
    int iterations = readInt(in);
    if (iterations <= 0 || iterations > MAX_ITERATIONS) {
      throw new IOException("Unsupported backup KDF iteration count");
    }
    byte[] salt = new byte[SALT_LENGTH];
    byte[] iv = new byte[IV_LENGTH];
    readFully(in, salt);
    readFully(in, iv);

    Cipher cipher = Cipher.getInstance(TRANSFORMATION);
    cipher.init(
        Cipher.DECRYPT_MODE,
        deriveKey(passphrase, salt, iterations),
        new GCMParameterSpec(TAG_BITS, iv));
    writeCipher(cipher, in, out);
  }

  private static byte[] buildV2Header(int iterations, long totalLength, byte[] salt, byte[] iv) {
    ByteArrayOutputStream header = new ByteArrayOutputStream(V2_HEADER_LENGTH);
    header.write(MAGIC_V2, 0, MAGIC_V2.length);
    writeInt(header, iterations);
    for (int shift = 56; shift >= 0; shift -= 8) {
      header.write((int) ((totalLength >>> shift) & 0xFF));
    }
    header.write(salt, 0, salt.length);
    header.write(iv, 0, iv.length);
    return header.toByteArray();
  }

  private static void writeCipher(Cipher cipher, InputStream in, OutputStream out)
      throws IOException, GeneralSecurityException {
    byte[] buffer = new byte[8192];
    int read;
    while ((read = in.read(buffer)) != -1) {
      byte[] chunk = cipher.update(buffer, 0, read);
      if (chunk != null) {
        out.write(chunk);
      }
    }
    byte[] finalChunk = cipher.doFinal();
    if (finalChunk != null) {
      out.write(finalChunk);
    }
    out.flush();
  }

  private static long copy(InputStream in, OutputStream out) throws IOException {
    byte[] buffer = new byte[8192];
    long total = 0;
    int read;
    while ((read = in.read(buffer)) != -1) {
      out.write(buffer, 0, read);
      total += read;
    }
    out.flush();
    return total;
  }

  private static SecretKeySpec deriveKey(char[] passphrase, byte[] salt, int iterations)
      throws GeneralSecurityException {
    PBEKeySpec spec = new PBEKeySpec(passphrase, salt, iterations, KEY_BITS);
    try {
      byte[] key = SecretKeyFactory.getInstance(KEY_ALGORITHM).generateSecret(spec).getEncoded();
      return new SecretKeySpec(key, "AES");
    } finally {
      spec.clearPassword();
    }
  }

  private static byte[] randomBytes(int length) {
    byte[] bytes = new byte[length];
    new SecureRandom().nextBytes(bytes);
    return bytes;
  }

  // Removes plaintext spools left by a killed predecessor export. Exports
  // are serialized by the AppDatabase lock in DatabaseBackup, so no live
  // spool from a concurrent encrypt can be swept here.
  private static void sweepStalePlainSpools() {
    String tmpDir = System.getProperty("java.io.tmpdir");
    if (tmpDir == null) {
      return;
    }
    File[] stale =
        new File(tmpDir)
            .listFiles((dir, name) -> name.startsWith("gmbk-plain") && name.endsWith(".tmp"));
    if (stale != null) {
      for (File file : stale) {
        deleteQuietly(file);
      }
    }
  }

  private static void deleteQuietly(File file) {
    try {
      if (file.exists()) {
        file.delete();
      }
    } catch (RuntimeException ignored) {
      // Best-effort spool cleanup.
    }
  }

  private static void writeInt(ByteArrayOutputStream out, int value) {
    out.write((value >>> 24) & 0xFF);
    out.write((value >>> 16) & 0xFF);
    out.write((value >>> 8) & 0xFF);
    out.write(value & 0xFF);
  }

  private static int readBe32(byte[] bytes, int offset) {
    return ((bytes[offset] & 0xFF) << 24)
        | ((bytes[offset + 1] & 0xFF) << 16)
        | ((bytes[offset + 2] & 0xFF) << 8)
        | (bytes[offset + 3] & 0xFF);
  }

  private static long readBe64(byte[] bytes, int offset) {
    long value = 0;
    for (int i = 0; i < 8; i++) {
      value = (value << 8) | (bytes[offset + i] & 0xFFL);
    }
    return value;
  }

  private static int readInt(InputStream in) throws IOException {
    byte[] bytes = new byte[4];
    readFully(in, bytes);
    return readBe32(bytes, 0);
  }

  private static void readFully(InputStream in, byte[] target) throws IOException {
    readFully(in, target, 0, target.length);
  }

  private static void readFully(InputStream in, byte[] target, int offset, int length)
      throws IOException {
    int position = offset;
    int end = offset + length;
    while (position < end) {
      int read = in.read(target, position, end - position);
      if (read < 0) {
        throw new EOFException("Encrypted backup is truncated");
      }
      position += read;
    }
  }
}
