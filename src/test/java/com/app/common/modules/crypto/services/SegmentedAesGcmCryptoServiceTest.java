package com.app.common.modules.crypto.services;

import com.app.common.modules.crypto.exceptions.CryptoException;
import com.app.common.modules.crypto.helpers.KeyMaterialHelper;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class SegmentedAesGcmCryptoServiceTest {
    private static final String PASSWORD = DcamSegmentedGcmContractVector.TEST_PASSWORD;
    private static final int FILE_HEADER_BYTES = 96;
    private static final int RECORD_HEADER_BYTES = 96;
    private static final int EMPTY_RECORD_BYTES = RECORD_HEADER_BYTES + 16;

    @TempDir
    Path root;

    @Test
    void buildsContractVectorWithOneThousandIterations() {
        byte[] encrypted = DcamSegmentedGcmContractVector.encrypted();

        assertEquals(9_276, encrypted.length);
        assertEquals(4_200, DcamSegmentedGcmContractVector.plaintext().length);
        assertEquals(1_000, ByteBuffer.wrap(encrypted, 28, Integer.BYTES)
                .order(ByteOrder.BIG_ENDIAN).getInt());
    }

    @Test
    void detectsAndDecryptsSegmentedAesGcmWithoutUsingFilename() throws Exception {
        Path encrypted = root.resolve("recording-without-enc-extension.data");
        Path output = root.resolve("recording.mp4");
        Files.write(encrypted, DcamSegmentedGcmContractVector.encrypted());
        SegmentedAesGcmCryptoService service = service();

        assertTrue(service.isSegmentedAesGcm(encrypted));
        service.decrypt(encrypted, output, PASSWORD);

        assertArrayEquals(DcamSegmentedGcmContractVector.plaintext(),
                Files.readAllBytes(output));
    }

    @Test
    void decryptsOneThousandIterationFile() throws Exception {
        byte[] plaintext = "minimum-kdf".getBytes(StandardCharsets.UTF_8);
        Path encrypted = root.resolve("minimum-kdf_enc.mp4");
        Path output = root.resolve("minimum-kdf.mp4");
        Files.write(encrypted, encryptedFile(plaintext, 1_000));

        service().decrypt(encrypted, output, PASSWORD);

        assertArrayEquals(plaintext, Files.readAllBytes(output));
    }


    @Test
    void rejectsKdfBelowOneThousand() throws Exception {
        byte[] encryptedBytes = encryptedFile(
                "below-minimum".getBytes(StandardCharsets.UTF_8), 1_000);
        setKdfIterations(encryptedBytes, 999);
        Path encrypted = root.resolve("below-minimum_enc.mp4");
        Path output = root.resolve("below-minimum.mp4");
        Files.write(encrypted, encryptedBytes);

        CryptoException error = assertThrows(CryptoException.class,
                () -> service().decrypt(encrypted, output, PASSWORD));

        assertTrue(error.getMessage().contains("header fields"));
        assertFalse(Files.exists(output));
    }

    @Test
    void rejectsTamperedGcmTag() throws Exception {
        byte[] encryptedBytes = DcamSegmentedGcmContractVector.encrypted();
        encryptedBytes[FILE_HEADER_BYTES + RECORD_HEADER_BYTES] ^= 1;
        Path encrypted = root.resolve("tampered_enc.mp4");
        Path output = root.resolve("tampered.mp4");
        Files.write(encrypted, encryptedBytes);

        assertThrows(CryptoException.class,
                () -> service().decrypt(encrypted, output, PASSWORD));

        assertFalse(Files.exists(output));
    }

    @Test
    void mirrorMagicKeepsSegmentedClassificationWhenPrimaryIsDamaged() throws Exception {
        byte[] encryptedBytes = DcamSegmentedGcmContractVector.encrypted();
        encryptedBytes[0] ^= 1;
        Path encrypted = root.resolve("damaged-header.mp4");
        Path output = root.resolve("damaged-header-output.mp4");
        Files.write(encrypted, encryptedBytes);
        SegmentedAesGcmCryptoService service = service();

        assertTrue(service.isSegmentedAesGcm(encrypted));
        assertThrows(CryptoException.class,
                () -> service.decrypt(encrypted, output, PASSWORD));

        assertFalse(Files.exists(output));
    }

    @Test
    void rejectsMissingFinal() throws Exception {
        byte[] encryptedBytes = DcamSegmentedGcmContractVector.encrypted();
        Path encrypted = root.resolve("missing-final.mp4");
        Path output = root.resolve("missing-final-output.mp4");
        Files.write(encrypted,
                Arrays.copyOf(encryptedBytes, encryptedBytes.length - EMPTY_RECORD_BYTES));

        assertThrows(CryptoException.class,
                () -> service().decrypt(encrypted, output, PASSWORD));

        assertFalse(Files.exists(output));
    }

    @Test
    void rejectsZeroDataCommitReexpansion() throws Exception {
        byte[] encryptedBytes = DcamSegmentedGcmContractVector.encrypted();
        byte[] withoutFinal = Arrays.copyOf(
                encryptedBytes, encryptedBytes.length - EMPTY_RECORD_BYTES);
        byte[] fileHeader = Arrays.copyOf(encryptedBytes, FILE_HEADER_BYTES);
        byte[] key = deriveKey(PASSWORD, Arrays.copyOfRange(fileHeader, 40, 56),
                DcamSegmentedGcmContractVector.KDF_ITERATIONS);
        byte[] reexpandCommit;
        byte[] reexpandedFinal;
        try {
            reexpandCommit = encryptedEmptyRecord(fileHeader, key, 2, 7L, 7L, 4_300L,
                    HexFormat.of().parseHex("9192939495969798999a9b9c"));
            reexpandedFinal = encryptedEmptyRecord(fileHeader, key, 4, 8L, 0L, 4_300L,
                    HexFormat.of().parseHex("a1a2a3a4a5a6a7a8a9aaabac"));
        } finally {
            KeyMaterialHelper.clear(key);
        }
        byte[] invalid = ByteBuffer.allocate(
                withoutFinal.length + reexpandCommit.length + reexpandedFinal.length)
                .put(withoutFinal).put(reexpandCommit).put(reexpandedFinal).array();
        Path encrypted = root.resolve("reexpanded-truncate.mp4");
        Path output = root.resolve("reexpanded-truncate-output.mp4");
        Files.write(encrypted, invalid);

        CryptoException error = assertThrows(CryptoException.class,
                () -> service().decrypt(encrypted, output, PASSWORD));

        assertTrue(error.getMessage().contains("zero-DATA COMMIT"));
        assertFalse(Files.exists(output));
    }

    @Test
    void rejectsAutocommitTailThatChangesCommittedPrefix() throws Exception {
        byte[] fileHeader = fileHeader(DcamSegmentedGcmContractVector.KDF_ITERATIONS);
        byte[] key = deriveKey(PASSWORD, Arrays.copyOfRange(fileHeader, 40, 56),
                DcamSegmentedGcmContractVector.KDF_ITERATIONS);
        byte[] first;
        byte[] changedPrefix;
        byte[] finalRecord;
        try {
            first = encryptedRecord(fileHeader, key, 1, 1L, 0L, 0L,
                    3, 3L, HexFormat.of().parseHex("3132333435363738393a3b3c"),
                    "abc".getBytes(StandardCharsets.UTF_8));
            changedPrefix = encryptedRecord(fileHeader, key, 1, 2L, 0L, 0L,
                    5, 5L, HexFormat.of().parseHex("4142434445464748494a4b4c"),
                    "xbcde".getBytes(StandardCharsets.UTF_8));
            finalRecord = encryptedEmptyRecord(fileHeader, key, 4, 3L, 0L, 5L,
                    HexFormat.of().parseHex("5152535455565758595a5b5c"));
        } finally {
            KeyMaterialHelper.clear(key);
        }
        byte[] invalid = ByteBuffer.allocate(
                fileHeader.length + first.length + changedPrefix.length + finalRecord.length)
                .put(fileHeader).put(first).put(changedPrefix).put(finalRecord).array();
        Path encrypted = root.resolve("changed-tail-prefix.mp4");
        Path output = root.resolve("changed-tail-prefix-output.mp4");
        Files.write(encrypted, invalid);

        CryptoException error = assertThrows(CryptoException.class,
                () -> service().decrypt(encrypted, output, PASSWORD));

        assertTrue(error.getMessage().contains("committed tail prefix"));
        assertFalse(Files.exists(output));
    }
    @Test
    void cancelsDuringMaximumCostPbkdf2() throws Exception {
        byte[] encryptedBytes = DcamSegmentedGcmContractVector.encrypted();
        setKdfIterations(encryptedBytes, 2_000_000);
        Path encrypted = root.resolve("cancel-kdf.mp4");
        Path output = root.resolve("cancel-kdf-output.mp4");
        Files.write(encrypted, encryptedBytes);
        AtomicInteger cancellationChecks = new AtomicInteger();

        assertThrows(CryptoException.class, () -> service().decrypt(
                encrypted, output, PASSWORD,
                () -> cancellationChecks.incrementAndGet() >= 2));

        assertTrue(cancellationChecks.get() >= 2);
        assertFalse(Files.exists(output));
    }

    private static byte[] encryptedFile(byte[] plaintext, int iterations) throws Exception {
        byte[] fileHeader = fileHeader(iterations);
        byte[] key = deriveKey(PASSWORD, Arrays.copyOfRange(fileHeader, 40, 56), iterations);
        try {
            byte[] data = encryptedRecord(fileHeader, key, 1, 1L, 0L, 0L,
                    plaintext.length, plaintext.length,
                    HexFormat.of().parseHex("0102030405060708090a0b0c"), plaintext);
            byte[] finalRecord = encryptedRecord(fileHeader, key, 4, 2L, 0L, 0L,
                    0, plaintext.length,
                    HexFormat.of().parseHex("1112131415161718191a1b1c"), new byte[0]);
            return ByteBuffer.allocate(fileHeader.length + data.length + finalRecord.length)
                    .put(fileHeader).put(data).put(finalRecord).array();
        } finally {
            KeyMaterialHelper.clear(key);
        }
    }

    private static byte[] fileHeader(int iterations) {
        byte[] encoded = new byte[FILE_HEADER_BYTES];
        ByteBuffer header = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
        byte[] magic = "DCAM-GCM-MEDIA\r\n".getBytes(StandardCharsets.US_ASCII);
        header.put(magic);
        header.putShort((short) 1);
        header.putShort((short) FILE_HEADER_BYTES);
        header.putInt(0);
        header.putInt(4_096);
        header.putInt(iterations);
        header.putShort((short) 1);
        header.putShort((short) 1);
        header.putShort((short) 12);
        header.putShort((short) 16);
        header.put(HexFormat.of().parseHex("0102030405060708090a0b0c0d0e0f10"));
        header.put(HexFormat.of().parseHex("1112131415161718191a1b1c1d1e1f20"));
        header.put(magic);
        header.putInt(0);
        writeCrc(encoded);
        return encoded;
    }

    private static byte[] deriveKey(String password, byte[] salt, int iterations) throws Exception {
        byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
        byte[] initialInput = Arrays.copyOf(salt, salt.length + Integer.BYTES);
        ByteBuffer.wrap(initialInput, salt.length, Integer.BYTES)
                .order(ByteOrder.BIG_ENDIAN).putInt(1);
        byte[] current = null;
        byte[] derived = null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(passwordBytes, "HmacSHA256"));
            current = mac.doFinal(initialInput);
            derived = current.clone();
            for (int iteration = 1; iteration < iterations; iteration++) {
                byte[] previous = current;
                current = mac.doFinal(previous);
                KeyMaterialHelper.clear(previous);
                for (int index = 0; index < derived.length; index++) {
                    derived[index] ^= current[index];
                }
            }
            return derived;
        } finally {
            KeyMaterialHelper.clear(passwordBytes);
            KeyMaterialHelper.clear(initialInput);
            KeyMaterialHelper.clear(current);
        }
    }

    private static byte[] encryptedRecord(byte[] fileHeader, byte[] key, int type,
            long sequence, long transactionId, long blockIndex, int plaintextBytes,
            long logicalLength, byte[] nonce, byte[] plaintext) throws Exception {
        byte[] recordHeader = new byte[RECORD_HEADER_BYTES];
        ByteBuffer header = ByteBuffer.wrap(recordHeader).order(ByteOrder.BIG_ENDIAN);
        header.put("DCRD".getBytes(StandardCharsets.US_ASCII));
        header.putShort((short) RECORD_HEADER_BYTES);
        header.put((byte) type);
        header.put((byte) 0);
        header.putInt(RECORD_HEADER_BYTES + 16 + plaintextBytes);
        header.putLong(sequence);
        header.putLong(transactionId);
        header.putLong(blockIndex);
        header.putInt(plaintextBytes);
        header.putInt(0);
        header.putLong(logicalLength);
        header.put(nonce);
        writeCrc(recordHeader);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, nonce));
        cipher.updateAAD(fileHeader);
        cipher.updateAAD(recordHeader);
        byte[] sealed = cipher.doFinal(plaintext);
        int ciphertextBytes = sealed.length - 16;
        try {
            return ByteBuffer.allocate(recordHeader.length + sealed.length)
                    .put(recordHeader)
                    .put(sealed, ciphertextBytes, 16)
                    .put(sealed, 0, ciphertextBytes)
                    .array();
        } finally {
            KeyMaterialHelper.clear(sealed);
        }
    }

    private static byte[] encryptedEmptyRecord(byte[] fileHeader, byte[] key, int type,
            long sequence, long transactionId, long logicalLength, byte[] nonce) throws Exception {
        byte[] recordHeader = new byte[RECORD_HEADER_BYTES];
        ByteBuffer header = ByteBuffer.wrap(recordHeader).order(ByteOrder.BIG_ENDIAN);
        header.put("DCRD".getBytes(StandardCharsets.US_ASCII));
        header.putShort((short) RECORD_HEADER_BYTES);
        header.put((byte) type);
        header.put((byte) 0);
        header.putInt(EMPTY_RECORD_BYTES);
        header.putLong(sequence);
        header.putLong(transactionId);
        header.putLong(0L);
        header.putInt(0);
        header.putInt(0);
        header.putLong(logicalLength);
        header.put(nonce);
        CRC32 crc = new CRC32();
        crc.update(recordHeader, 0, 92);
        header.position(92);
        header.putInt((int) crc.getValue());

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, nonce));
        cipher.updateAAD(fileHeader);
        cipher.updateAAD(recordHeader);
        byte[] tag = cipher.doFinal();
        return ByteBuffer.allocate(recordHeader.length + tag.length)
                .put(recordHeader).put(tag).array();
    }

    private static void setKdfIterations(byte[] encryptedBytes, int iterations) {
        ByteBuffer.wrap(encryptedBytes, 28, Integer.BYTES)
                .order(ByteOrder.BIG_ENDIAN).putInt(iterations);
        writeCrc(encryptedBytes);
    }

    private static void writeCrc(byte[] header) {
        CRC32 crc = new CRC32();
        crc.update(header, 0, 92);
        ByteBuffer.wrap(header, 92, Integer.BYTES)
                .order(ByteOrder.BIG_ENDIAN).putInt((int) crc.getValue());
    }

    private static SegmentedAesGcmCryptoService service() {
        return new SegmentedAesGcmCryptoService(new AesGcmCryptoService());
    }

}
