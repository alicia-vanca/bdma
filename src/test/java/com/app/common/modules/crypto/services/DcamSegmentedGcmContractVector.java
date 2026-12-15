package com.app.common.modules.crypto.services;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.zip.CRC32;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

public final class DcamSegmentedGcmContractVector {
    public static final int KDF_ITERATIONS = 1_000;
    public static final String TEST_PASSWORD = "segmented-gcm-test-password";

    private static final int FILE_HEADER_BYTES = 96;
    private static final int RECORD_HEADER_BYTES = 96;
    private static final byte[] PLAINTEXT = buildPlaintext();

    private DcamSegmentedGcmContractVector() {
    }

    public static byte[] encrypted() {
        return buildEncrypted(TEST_PASSWORD);
    }

    public static byte[] plaintext() {
        return PLAINTEXT.clone();
    }

    private static byte[] buildEncrypted(String password) {
        byte[] fileHeader = fileHeader();
        byte[] key;
        try {
            key = deriveKey(password, sequence(0x01, 16));
        } catch (GeneralSecurityException error) {
            throw new ExceptionInInitializerError(error);
        }
        byte[] initial = patternedPlaintext();
        ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
        encrypted.writeBytes(fileHeader);
        try {
            encrypted.writeBytes(record(fileHeader, key, 1, 1, 0, 0, 0, 4096,
                    sequence(0x21, 12), Arrays.copyOfRange(initial, 0, 4096)));
            encrypted.writeBytes(record(fileHeader, key, 1, 2, 0, 1, 0, 4300,
                    sequence(0x31, 12), Arrays.copyOfRange(initial, 4096, 4300)));
            encrypted.writeBytes(record(fileHeader, key, 3, 3, 0, 0, 0, 4300,
                    sequence(0x41, 12), new byte[0]));
            encrypted.writeBytes(record(fileHeader, key, 1, 4, 4, 0, 0, 0,
                    sequence(0x51, 12), Arrays.copyOfRange(PLAINTEXT, 0, 4096)));
            encrypted.writeBytes(record(fileHeader, key, 2, 5, 4, 0, 1, 4300,
                    sequence(0x61, 12), new byte[0]));
            encrypted.writeBytes(record(fileHeader, key, 2, 6, 6, 0, 0, 4200,
                    sequence(0x71, 12), new byte[0]));
            encrypted.writeBytes(record(fileHeader, key, 4, 7, 0, 0, 0, 4200,
                    sequence(0x81, 12), new byte[0]));
            return encrypted.toByteArray();
        } catch (GeneralSecurityException error) {
            throw new ExceptionInInitializerError(error);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    private static byte[] buildPlaintext() {
        byte[] plaintext = patternedPlaintext();
        for (int index = 100; index < 132; index++) {
            plaintext[index] ^= (byte) 0xa5;
        }
        return Arrays.copyOf(plaintext, 4200);
    }

    private static byte[] patternedPlaintext() {
        byte[] plaintext = new byte[4300];
        for (int index = 0; index < plaintext.length; index++) {
            plaintext[index] = (byte) (index * 31 + 7);
        }
        return plaintext;
    }

    private static byte[] fileHeader() {
        byte[] encoded = new byte[FILE_HEADER_BYTES];
        ByteBuffer header = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
        byte[] magic = "DCAM-GCM-MEDIA\r\n".getBytes(StandardCharsets.US_ASCII);
        header.put(magic);
        header.putShort((short) 1);
        header.putShort((short) FILE_HEADER_BYTES);
        header.putInt(0);
        header.putInt(4096);
        header.putInt(KDF_ITERATIONS);
        header.putShort((short) 1);
        header.putShort((short) 1);
        header.putShort((short) 12);
        header.putShort((short) 16);
        header.put(sequence(0x01, 16));
        header.put(sequence(0x11, 16));
        header.put(magic);
        header.putInt(0);
        writeCrc(encoded);
        return encoded;
    }

    private static byte[] deriveKey(String password, byte[] salt)
            throws GeneralSecurityException {
        PBEKeySpec keySpec = new PBEKeySpec(
                password.toCharArray(), salt, KDF_ITERATIONS, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(keySpec).getEncoded();
        } finally {
            keySpec.clearPassword();
        }
    }

    private static byte[] record(byte[] fileHeader, byte[] key, int type,
            long sequence, long transactionId, long blockIndex, int relatedCount,
            long logicalLength, byte[] nonce, byte[] plaintext)
            throws GeneralSecurityException {
        byte[] recordHeader = new byte[RECORD_HEADER_BYTES];
        ByteBuffer header = ByteBuffer.wrap(recordHeader).order(ByteOrder.BIG_ENDIAN);
        header.put("DCRD".getBytes(StandardCharsets.US_ASCII));
        header.putShort((short) RECORD_HEADER_BYTES);
        header.put((byte) type);
        header.put((byte) 0);
        header.putInt(RECORD_HEADER_BYTES + 16 + plaintext.length);
        header.putLong(sequence);
        header.putLong(transactionId);
        header.putLong(blockIndex);
        header.putInt(plaintext.length);
        header.putInt(relatedCount);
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
            Arrays.fill(sealed, (byte) 0);
        }
    }

    private static void writeCrc(byte[] header) {
        CRC32 crc = new CRC32();
        crc.update(header, 0, 92);
        ByteBuffer.wrap(header, 92, Integer.BYTES)
                .order(ByteOrder.BIG_ENDIAN).putInt((int) crc.getValue());
    }

    private static byte[] sequence(int first, int length) {
        byte[] bytes = new byte[length];
        for (int index = 0; index < length; index++) {
            bytes[index] = (byte) (first + index);
        }
        return bytes;
    }
}
