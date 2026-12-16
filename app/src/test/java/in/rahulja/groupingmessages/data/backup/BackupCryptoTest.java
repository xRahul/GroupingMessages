package in.rahulja.groupingmessages.data.backup;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import org.junit.Test;

public class BackupCryptoTest {

  private static final char[] PASSPHRASE = "correct horse battery staple".toCharArray();

  private static byte[] payload() {
    byte[] data = new byte[64 * 1024];
    for (int i = 0; i < data.length; i++) {
      data[i] = (byte) (i * 31 + 7);
    }
    return data;
  }

  @Test
  public void encryptedRoundTripRestoresExactBytes() throws Exception {
    byte[] plain = payload();
    ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
    BackupCrypto.encrypt(new ByteArrayInputStream(plain), encrypted, PASSPHRASE);

    assertTrue(BackupCrypto.isEncrypted(new ByteArrayInputStream(encrypted.toByteArray())));
    assertFalse(Arrays.equals(plain, encrypted.toByteArray()));

    ByteArrayOutputStream decrypted = new ByteArrayOutputStream();
    BackupCrypto.decrypt(new ByteArrayInputStream(encrypted.toByteArray()), decrypted, PASSPHRASE);
    assertArrayEquals(plain, decrypted.toByteArray());
  }

  @Test
  public void encryptTwiceUsesFreshSaltAndIv() throws Exception {
    byte[] plain = payload();
    ByteArrayOutputStream first = new ByteArrayOutputStream();
    ByteArrayOutputStream second = new ByteArrayOutputStream();
    BackupCrypto.encrypt(new ByteArrayInputStream(plain), first, PASSPHRASE);
    BackupCrypto.encrypt(new ByteArrayInputStream(plain), second, PASSPHRASE);
    byte[] firstBytes = first.toByteArray();
    byte[] secondBytes = second.toByteArray();

    // Header: magic@0..4, iterations@5..8, total length@9..16,
    // salt@17..32, IV@33..44.
    assertFalse(
        "two encrypt calls must use fresh salt bytes",
        Arrays.equals(
            Arrays.copyOfRange(firstBytes, 17, 33), Arrays.copyOfRange(secondBytes, 17, 33)));
    assertFalse(
        "two encrypt calls must use fresh IV bytes",
        Arrays.equals(
            Arrays.copyOfRange(firstBytes, 33, 45), Arrays.copyOfRange(secondBytes, 33, 45)));

    ByteArrayOutputStream firstDecrypted = new ByteArrayOutputStream();
    BackupCrypto.decrypt(new ByteArrayInputStream(firstBytes), firstDecrypted, PASSPHRASE);
    assertArrayEquals(plain, firstDecrypted.toByteArray());
    ByteArrayOutputStream secondDecrypted = new ByteArrayOutputStream();
    BackupCrypto.decrypt(new ByteArrayInputStream(secondBytes), secondDecrypted, PASSPHRASE);
    assertArrayEquals(plain, secondDecrypted.toByteArray());
  }

  @Test
  public void encryptSweepsStalePlainSpoolsAtExportStart() throws Exception {
    java.io.File stale = java.io.File.createTempFile("gmbk-plain-stale", ".tmp");
    assertTrue(stale.exists());
    BackupCrypto.encrypt(
        new ByteArrayInputStream(payload()), new ByteArrayOutputStream(), PASSPHRASE);
    assertFalse("stale gmbk-plain spool must be swept at export start", stale.exists());
  }

  @Test
  public void wrongPassphraseFailsClosed() throws Exception {
    ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
    BackupCrypto.encrypt(new ByteArrayInputStream(payload()), encrypted, PASSPHRASE);

    try {
      BackupCrypto.decrypt(
          new ByteArrayInputStream(encrypted.toByteArray()),
          new ByteArrayOutputStream(),
          "wrong passphrase".toCharArray());
      fail("decrypt should reject a wrong passphrase");
    } catch (GeneralSecurityException expected) {
      // GCM authentication failure
    }
  }

  @Test
  public void tamperedCiphertextFailsClosed() throws Exception {
    ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
    BackupCrypto.encrypt(new ByteArrayInputStream(payload()), encrypted, PASSPHRASE);
    byte[] tampered = encrypted.toByteArray();
    tampered[tampered.length - 1] ^= 0x01;

    try {
      BackupCrypto.decrypt(
          new ByteArrayInputStream(tampered), new ByteArrayOutputStream(), PASSPHRASE);
      fail("decrypt should reject tampered ciphertext");
    } catch (GeneralSecurityException expected) {
      // GCM authentication failure
    }
  }

  @Test
  public void plaintextIsNotMistakenForEncrypted() throws Exception {
    assertFalse(
        BackupCrypto.isEncrypted(new ByteArrayInputStream("SQLite format 3\u0000".getBytes())));
  }

  // ---- v-next (GMBK2) container: authenticated total-length field ----

  private static long readBe64(byte[] bytes, int offset) {
    long value = 0;
    for (int i = 0; i < 8; i++) {
      value = (value << 8) | (bytes[offset + i] & 0xFFL);
    }
    return value;
  }

  @Test
  public void encryptWritesVnextMagicAndAuthenticatedTotalLength() throws Exception {
    ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
    BackupCrypto.encrypt(new ByteArrayInputStream(payload()), encrypted, PASSPHRASE);
    byte[] bytes = encrypted.toByteArray();

    // Header offsets: magic[0..4] "GMBK2", iterations BE u32 @5..8,
    // total length BE i64 @9..16, salt @17..32, IV @33..44, ciphertext @45.
    assertArrayEquals(new byte[] {'G', 'M', 'B', 'K', '2'}, java.util.Arrays.copyOf(bytes, 5));
    assertEquals(
        "declared total length must equal actual container length",
        bytes.length,
        readBe64(bytes, 9));
    assertTrue(BackupCrypto.isEncrypted(new ByteArrayInputStream(bytes)));

    ByteArrayOutputStream decrypted = new ByteArrayOutputStream();
    BackupCrypto.decrypt(new ByteArrayInputStream(bytes), decrypted, PASSPHRASE);
    assertArrayEquals(payload(), decrypted.toByteArray());
  }

  @Test
  public void truncatedVnextClassifiedTruncatedBeforePasswordCheck() throws Exception {
    ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
    BackupCrypto.encrypt(new ByteArrayInputStream(payload()), encrypted, PASSPHRASE);
    byte[] truncated = java.util.Arrays.copyOf(encrypted.toByteArray(), encrypted.size() - 10);

    try {
      // Wrong passphrase on purpose: length classification must win over password.
      BackupCrypto.decrypt(
          new ByteArrayInputStream(truncated),
          new ByteArrayOutputStream(),
          "wrong passphrase".toCharArray());
      fail("truncated v-next container should be rejected");
    } catch (java.io.IOException expected) {
      String message = String.valueOf(expected.getMessage()).toLowerCase(java.util.Locale.ROOT);
      assertTrue(message, message.contains("truncated"));
    } catch (GeneralSecurityException wrongKind) {
      fail("truncated container must not be classified as wrong-passphrase: " + wrongKind);
    }
  }

  @Test
  public void tamperedTotalLengthClassifiedBeforePasswordCheck() throws Exception {
    ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
    BackupCrypto.encrypt(new ByteArrayInputStream(payload()), encrypted, PASSPHRASE);
    byte[] tampered = encrypted.toByteArray();
    long declared = tampered.length + 1000L;
    for (int i = 0; i < 8; i++) {
      tampered[9 + i] = (byte) ((declared >>> (56 - 8 * i)) & 0xFF);
    }
    try {
      BackupCrypto.decrypt(
          new ByteArrayInputStream(tampered), new ByteArrayOutputStream(), PASSPHRASE);
      fail("tampered total-length field should be rejected");
    } catch (java.io.IOException expected) {
      String message = String.valueOf(expected.getMessage()).toLowerCase(java.util.Locale.ROOT);
      assertTrue(message, message.contains("truncated"));
    } catch (GeneralSecurityException wrongKind) {
      fail("length mismatch must be classified before password/AAD check: " + wrongKind);
    }
  }

  @Test
  public void legacyGmbk1FixtureStillDecrypts() throws Exception {
    byte[] legacy = buildLegacyGmbk1(payload(), PASSPHRASE, 1000);
    assertTrue(BackupCrypto.isEncrypted(new ByteArrayInputStream(legacy)));
    ByteArrayOutputStream decrypted = new ByteArrayOutputStream();
    BackupCrypto.decrypt(new ByteArrayInputStream(legacy), decrypted, PASSPHRASE);
    assertArrayEquals(payload(), decrypted.toByteArray());
  }

  /** Independent GMBK1 fixture builder (legacy format: fixed 1000 iterations here). */
  private static byte[] buildLegacyGmbk1(byte[] plain, char[] passphrase, int iterations)
      throws Exception {
    byte[] salt = new byte[16];
    byte[] iv = new byte[12];
    for (int i = 0; i < salt.length; i++) {
      salt[i] = (byte) (i + 1);
    }
    for (int i = 0; i < iv.length; i++) {
      iv[i] = (byte) (i + 40);
    }
    javax.crypto.spec.PBEKeySpec spec =
        new javax.crypto.spec.PBEKeySpec(passphrase, salt, iterations, 256);
    byte[] keyBytes;
    try {
      keyBytes =
          javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
              .generateSecret(spec)
              .getEncoded();
    } finally {
      spec.clearPassword();
    }
    javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(
        javax.crypto.Cipher.ENCRYPT_MODE,
        new javax.crypto.spec.SecretKeySpec(keyBytes, "AES"),
        new javax.crypto.spec.GCMParameterSpec(128, iv));
    byte[] ciphertext = cipher.doFinal(plain);
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    out.write(new byte[] {'G', 'M', 'B', 'K', '1'});
    out.write((iterations >>> 24) & 0xFF);
    out.write((iterations >>> 16) & 0xFF);
    out.write((iterations >>> 8) & 0xFF);
    out.write(iterations & 0xFF);
    out.write(salt);
    out.write(iv);
    out.write(ciphertext);
    return out.toByteArray();
  }
}
