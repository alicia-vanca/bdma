package com.app.common.modules.crypto.services;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.zip.CRC32;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Service;

import com.app.common.modules.crypto.dtos.AesGcmCryptoRequest;
import com.app.common.modules.crypto.exceptions.CryptoException;
import com.app.common.modules.crypto.helpers.KeyMaterialHelper;

@Service
public class SegmentedAesGcmCryptoService {
    private static final int FILE_HEADER_BYTES = 96;
    private static final int RECORD_HEADER_BYTES = 96;
    private static final int TAG_BYTES = 16;
    private static final int NONCE_BYTES = 12;
    private static final int SALT_BYTES = 16;
    private static final int FILE_ID_BYTES = 16;
    private static final int AES_KEY_BYTES = 32;
    private static final int MIN_BLOCK_BYTES = 4 * 1024;
    private static final int MAX_BLOCK_BYTES = 1024 * 1024;
    private static final int MIN_KDF_ITERATIONS = 1_000;
    private static final int MAX_KDF_ITERATIONS = 2_000_000;
    private static final int TYPE_DATA = 1;
    private static final int TYPE_COMMIT = 2;
    private static final int TYPE_CHECKPOINT = 3;
    private static final int TYPE_FINAL = 4;
    private static final int FORMAT_REVISION = 1;
    private static final int KDF_ID_PBKDF2_HMAC_SHA256 = 1;
    private static final int CIPHER_ID_AES_256_GCM = 1;
    private static final int FILE_HEADER_CRC_OFFSET = 92;
    private static final int RECORD_HEADER_CRC_OFFSET = 92;
    private static final int RECORD_FIXED_BYTES = RECORD_HEADER_BYTES + TAG_BYTES;
    private static final byte[] FILE_MAGIC =
            "DCAM-GCM-MEDIA\r\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] RECORD_MAGIC =
            "DCRD".getBytes(StandardCharsets.US_ASCII);

    private final AesGcmCryptoService aesGcmCryptoService;

    public SegmentedAesGcmCryptoService(AesGcmCryptoService aesGcmCryptoService) {
        this.aesGcmCryptoService = aesGcmCryptoService;
    }

    public boolean isSegmentedAesGcm(Path encryptedFile) {
        requireRegularFile(encryptedFile);
        try (FileChannel channel = FileChannel.open(encryptedFile, StandardOpenOption.READ)) {
            int prefixBytes = (int) Math.min(channel.size(), FILE_HEADER_BYTES);
            byte[] prefix = readBytes(channel, 0L, prefixBytes);
            return prefix.length >= FILE_MAGIC.length && matches(prefix, 0, FILE_MAGIC)
                    || prefix.length >= 72 + FILE_MAGIC.length && matches(prefix, 72, FILE_MAGIC);
        } catch (IOException error) {
            throw new CryptoException("Cannot inspect Segmented AES-GCM media format: " + encryptedFile, error);
        }
    }

    public void decrypt(Path encryptedFile, Path outputFile, String password) {
        decrypt(encryptedFile, outputFile, password, null);
    }

    public void decrypt(Path encryptedFile, Path outputFile, String password,
            BooleanSupplier isCancelled) {
        requireRegularFile(encryptedFile);
        if (outputFile == null) throw new CryptoException("Decrypted output file must not be null.");
        if (encryptedFile.toAbsolutePath().normalize()
                .equals(outputFile.toAbsolutePath().normalize())) {
            throw new CryptoException("Segmented-GCM input and output files must be different.");
        }

        byte[] key = null;
        Path temporary = null;
        try (FileChannel channel = FileChannel.open(encryptedFile, StandardOpenOption.READ)) {
            Header header = readHeader(channel);
            key = deriveKey(header, password, isCancelled);
            LogicalState state = scan(channel, header, key, isCancelled);
            Path absoluteOutput = outputFile.toAbsolutePath().normalize();
            Path parent = absoluteOutput.getParent();
            if (parent == null) throw new IOException("Decrypted output directory is unavailable.");
            Files.createDirectories(parent);
            temporary = Files.createTempFile(parent,
                    "." + absoluteOutput.getFileName() + ".gcm-", ".tmp");
            writePlaintext(channel, temporary, header, key, state, isCancelled);
            Files.move(temporary, absoluteOutput, StandardCopyOption.REPLACE_EXISTING);
            temporary = null;
        } catch (CryptoException error) {
            throw error;
        } catch (IOException | GeneralSecurityException error) {
            throw new CryptoException("Segmented AES-GCM media decryption failed: "
                    + encryptedFile, error);
        } finally {
            KeyMaterialHelper.clear(key);
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private LogicalState scan(FileChannel channel, Header header, byte[] key,
            BooleanSupplier isCancelled) throws IOException {
        long fileBytes = channel.size();
        long offset = FILE_HEADER_BYTES;
        long expectedSequence = 1L;
        Set<String> nonces = new HashSet<>();
        LogicalState state = new LogicalState(header.blockBytes);

        while (offset < fileBytes) {
            checkInterrupted(isCancelled);
            if (state.finalSeen) {
                throw new CryptoException("Segmented-GCM file contains bytes after FINAL.");
            }
            if (fileBytes - offset < RECORD_HEADER_BYTES) {
                throw new CryptoException("Segmented-GCM record header is truncated.");
            }
            byte[] encodedHeader = readBytes(channel, offset, RECORD_HEADER_BYTES);
            RecordHeader record = parseRecordHeader(header, encodedHeader);
            if (record.logicalLength > fileBytes) {
                throw new CryptoException("Segmented-GCM logical length exceeds physical file size.");
            }
            if (record.sequence != expectedSequence) {
                throw new CryptoException("Segmented-GCM record sequence is not contiguous.");
            }
            expectedSequence++;
            long recordEnd;
            try {
                recordEnd = Math.addExact(offset, record.totalBytes);
            } catch (ArithmeticException error) {
                throw new CryptoException("Segmented-GCM record offset overflow.", error);
            }
            if (recordEnd > fileBytes) {
                throw new CryptoException("Segmented-GCM record payload is truncated.");
            }
            if (!nonces.add(HexFormat.of().formatHex(record.nonce))) {
                throw new CryptoException("Segmented-GCM nonce is duplicated.");
            }

            byte[] plaintext = decryptRecord(channel, offset, header, record, key);
            try {
                validateAutocommitTailPrefix(channel, header, key, state, record, plaintext);
                state.accept(new BlockRef(offset, record));
            } finally {
                KeyMaterialHelper.clear(plaintext);
            }
            offset = recordEnd;
        }

        if (!state.finalSeen) {
            throw new CryptoException("Segmented-GCM published media is missing FINAL.");
        }
        if (state.pendingTransactionId != 0L) {
            throw new CryptoException("Segmented-GCM file ended with an uncommitted transaction.");
        }
        return state;
    }

    private void validateAutocommitTailPrefix(FileChannel channel, Header header, byte[] key,
            LogicalState state, RecordHeader record, byte[] plaintext) throws IOException {
        if (record.type != TYPE_DATA || record.transactionId != 0L) return;
        int existingTailBytes = (int) (state.logicalLength % header.blockBytes);
        long expectedBlockIndex = state.logicalLength / header.blockBytes;
        if (existingTailBytes == 0 || record.blockIndex != expectedBlockIndex
                || plaintext.length < existingTailBytes) {
            return;
        }

        BlockRef previous = state.blocks.get(record.blockIndex);
        if (previous == null || previous.record.plaintextBytes < existingTailBytes) {
            throw new CryptoException("Segmented-GCM committed tail block is missing.");
        }
        byte[] previousPlaintext = decryptRecord(
                channel, previous.recordOffset, header, previous.record, key);
        try {
            for (int index = 0; index < existingTailBytes; index++) {
                if (previousPlaintext[index] != plaintext[index]) {
                    throw new CryptoException(
                            "Segmented-GCM autocommit DATA changed committed tail prefix.");
                }
            }
        } finally {
            KeyMaterialHelper.clear(previousPlaintext);
        }
    }
    private void writePlaintext(FileChannel encryptedChannel, Path temporary,
            Header header, byte[] key, LogicalState state, BooleanSupplier isCancelled)
            throws IOException {
        try (FileChannel output = FileChannel.open(temporary,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            long blockCount = blockCount(state.logicalLength, header.blockBytes);
            for (long blockIndex = 0L; blockIndex < blockCount; blockIndex++) {
                checkInterrupted(isCancelled);
                BlockRef block = state.blocks.get(blockIndex);
                if (block == null) {
                    throw new CryptoException("Segmented-GCM logical block is missing: " + blockIndex);
                }
                byte[] plaintext = decryptRecord(
                        encryptedChannel, block.recordOffset, header, block.record, key);
                try {
                    int expectedBytes = expectedBlockBytes(
                            state.logicalLength, blockIndex, header.blockBytes);
                    if (plaintext.length < expectedBytes) {
                        throw new CryptoException("Segmented-GCM logical block length is invalid: "
                                + blockIndex);
                    }
                    writeFully(output, ByteBuffer.wrap(plaintext, 0, expectedBytes));
                } finally {
                    KeyMaterialHelper.clear(plaintext);
                }
            }
            output.force(true);
        }
    }

    private byte[] decryptRecord(FileChannel channel, long recordOffset,
            Header header, RecordHeader record, byte[] key) throws IOException {
        byte[] tag = readBytes(channel, Math.addExact(recordOffset, RECORD_HEADER_BYTES), TAG_BYTES);
        byte[] ciphertext = readBytes(channel, Math.addExact(recordOffset, RECORD_FIXED_BYTES),
                record.plaintextBytes);
        byte[] sealed = new byte[ciphertext.length + TAG_BYTES];
        byte[] aad = new byte[FILE_HEADER_BYTES + RECORD_HEADER_BYTES];
        System.arraycopy(ciphertext, 0, sealed, 0, ciphertext.length);
        System.arraycopy(tag, 0, sealed, ciphertext.length, TAG_BYTES);
        System.arraycopy(header.encoded, 0, aad, 0, FILE_HEADER_BYTES);
        System.arraycopy(record.encoded, 0, aad, FILE_HEADER_BYTES, RECORD_HEADER_BYTES);
        try {
            byte[] plaintext = aesGcmCryptoService.decrypt(
                    new AesGcmCryptoRequest(sealed, key, record.nonce, aad));
            if (plaintext.length != record.plaintextBytes) {
                KeyMaterialHelper.clear(plaintext);
                throw new CryptoException("Segmented-GCM record plaintext length is invalid.");
            }
            return plaintext;
        } finally {
            KeyMaterialHelper.clear(tag);
            KeyMaterialHelper.clear(ciphertext);
            KeyMaterialHelper.clear(sealed);
            KeyMaterialHelper.clear(aad);
        }
    }

    private static Header readHeader(FileChannel channel) throws IOException {
        if (channel.size() < FILE_HEADER_BYTES) {
            throw new CryptoException("Segmented-GCM file header is truncated.");
        }
        byte[] encoded = readBytes(channel, 0L, FILE_HEADER_BYTES);
        if (!matches(encoded, 0, FILE_MAGIC) || !matches(encoded, 72, FILE_MAGIC)) {
            throw new CryptoException("Segmented-GCM file magic is invalid.");
        }
        if (Integer.toUnsignedLong(readInt(encoded, FILE_HEADER_CRC_OFFSET))
                != Integer.toUnsignedLong(crc32(encoded, 0, FILE_HEADER_CRC_OFFSET))) {
            throw new CryptoException("Segmented-GCM file header CRC is invalid.");
        }

        ByteBuffer buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
        buffer.position(FILE_MAGIC.length);
        int revision = Short.toUnsignedInt(buffer.getShort());
        int headerBytes = Short.toUnsignedInt(buffer.getShort());
        long flags = Integer.toUnsignedLong(buffer.getInt());
        int blockBytes = buffer.getInt();
        int kdfIterations = buffer.getInt();
        int kdfId = Short.toUnsignedInt(buffer.getShort());
        int cipherId = Short.toUnsignedInt(buffer.getShort());
        int nonceBytes = Short.toUnsignedInt(buffer.getShort());
        int tagBytes = Short.toUnsignedInt(buffer.getShort());
        byte[] salt = new byte[SALT_BYTES];
        byte[] fileId = new byte[FILE_ID_BYTES];
        buffer.get(salt);
        buffer.get(fileId);

        if (revision != FORMAT_REVISION || headerBytes != FILE_HEADER_BYTES || flags != 0L
                || kdfId != KDF_ID_PBKDF2_HMAC_SHA256
                || cipherId != CIPHER_ID_AES_256_GCM
                || nonceBytes != NONCE_BYTES || tagBytes != TAG_BYTES
                || !isZero(encoded, 88, 4)
                || blockBytes < MIN_BLOCK_BYTES || blockBytes > MAX_BLOCK_BYTES
                || Integer.bitCount(blockBytes) != 1
                || kdfIterations < MIN_KDF_ITERATIONS
                || kdfIterations > MAX_KDF_ITERATIONS
                || isAllZero(salt) || isAllZero(fileId)) {
            throw new CryptoException("Segmented-GCM file header fields are invalid.");
        }
        return new Header(blockBytes, kdfIterations, salt, encoded);
    }

    private static RecordHeader parseRecordHeader(Header header, byte[] encoded) {
        if (!matches(encoded, 0, RECORD_MAGIC)) {
            throw new CryptoException("Segmented-GCM record magic is invalid.");
        }
        if (Integer.toUnsignedLong(readInt(encoded, RECORD_HEADER_CRC_OFFSET))
                != Integer.toUnsignedLong(crc32(encoded, 0, RECORD_HEADER_CRC_OFFSET))) {
            throw new CryptoException("Segmented-GCM record header CRC is invalid.");
        }

        ByteBuffer buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
        buffer.position(RECORD_MAGIC.length);
        int headerBytes = Short.toUnsignedInt(buffer.getShort());
        int type = Byte.toUnsignedInt(buffer.get());
        int flags = Byte.toUnsignedInt(buffer.get());
        long totalBytesLong = Integer.toUnsignedLong(buffer.getInt());
        long sequence = buffer.getLong();
        long transactionId = buffer.getLong();
        long blockIndex = buffer.getLong();
        long plaintextBytesLong = Integer.toUnsignedLong(buffer.getInt());
        long relatedCountLong = Integer.toUnsignedLong(buffer.getInt());
        long logicalLength = buffer.getLong();
        byte[] nonce = new byte[NONCE_BYTES];
        buffer.get(nonce);

        if (headerBytes != RECORD_HEADER_BYTES || flags != 0 || !isZero(encoded, 64, 28)
                || totalBytesLong > Integer.MAX_VALUE
                || plaintextBytesLong > Integer.MAX_VALUE
                || relatedCountLong > Integer.MAX_VALUE
                || sequence <= 0L || transactionId < 0L || blockIndex < 0L
                || logicalLength < 0L || isAllZero(nonce)) {
            throw new CryptoException("Segmented-GCM record header fields are invalid.");
        }
        int plaintextBytes = (int) plaintextBytesLong;
        int relatedCount = (int) relatedCountLong;
        int totalBytes = (int) totalBytesLong;
        if (totalBytes != RECORD_FIXED_BYTES + plaintextBytes) {
            throw new CryptoException("Segmented-GCM total record size is invalid.");
        }

        RecordHeader record = new RecordHeader(type, totalBytes, sequence, transactionId,
                blockIndex, plaintextBytes, relatedCount, logicalLength, nonce, encoded);
        validateRecordHeader(header, record);
        return record;
    }

    private static void validateRecordHeader(Header header, RecordHeader record) {
        switch (record.type) {
            case TYPE_DATA -> {
                if (record.plaintextBytes <= 0 || record.plaintextBytes > header.blockBytes
                        || record.relatedCount != 0
                        || record.transactionId == 0L && record.logicalLength <= 0L
                        || record.transactionId > 0L && record.logicalLength != 0L) {
                    throw new CryptoException("Segmented-GCM DATA metadata is invalid.");
                }
            }
            case TYPE_COMMIT -> {
                if (record.transactionId <= 0L || record.blockIndex != 0L
                        || record.plaintextBytes != 0) {
                    throw new CryptoException("Segmented-GCM COMMIT metadata is invalid.");
                }
            }
            case TYPE_CHECKPOINT, TYPE_FINAL -> {
                if (record.transactionId != 0L || record.blockIndex != 0L
                        || record.plaintextBytes != 0 || record.relatedCount != 0) {
                    throw new CryptoException("Segmented-GCM control metadata is invalid.");
                }
            }
            default -> throw new CryptoException("Segmented-GCM record type is unsupported.");
        }
    }

    private static byte[] deriveKey(Header header, String password,
            BooleanSupplier isCancelled)
            throws GeneralSecurityException, InterruptedIOException {
        if (password == null || password.isBlank()) {
            throw new CryptoException("Segmented AES-GCM password is not configured.");
        }
        checkInterrupted(isCancelled);
        byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
        byte[] initialInput = Arrays.copyOf(header.salt, header.salt.length + Integer.BYTES);
        ByteBuffer.wrap(initialInput, header.salt.length, Integer.BYTES)
                .order(ByteOrder.BIG_ENDIAN).putInt(1);
        byte[] current = null;
        byte[] derived = null;
        byte[] result = null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(passwordBytes, "HmacSHA256"));
            current = mac.doFinal(initialInput);
            derived = current.clone();
            for (int iteration = 1; iteration < header.kdfIterations; iteration++) {
                if ((iteration & 1023) == 0) checkInterrupted(isCancelled);
                byte[] previous = current;
                current = mac.doFinal(previous);
                KeyMaterialHelper.clear(previous);
                for (int index = 0; index < derived.length; index++) {
                    derived[index] ^= current[index];
                }
            }
            if (derived.length != AES_KEY_BYTES) {
                KeyMaterialHelper.clear(derived);
                throw new CryptoException("Segmented-GCM derived key length is invalid.");
            }
            result = derived;
            return result;
        } finally {
            KeyMaterialHelper.clear(passwordBytes);
            KeyMaterialHelper.clear(initialInput);
            KeyMaterialHelper.clear(current);
            if (derived != result) KeyMaterialHelper.clear(derived);
        }
    }

    private static void requireRegularFile(Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            throw new CryptoException("Bodycam encrypted media file is missing: " + path);
        }
    }

    private static byte[] readBytes(FileChannel channel, long offset, int length)
            throws IOException {
        if (offset < 0L || length < 0) throw new IOException("Invalid file read range.");
        ByteBuffer buffer = ByteBuffer.allocate(length);
        while (buffer.hasRemaining()) {
            int bytesRead = channel.read(buffer, Math.addExact(offset, buffer.position()));
            if (bytesRead < 0) throw new IOException("Unexpected end of encrypted media file.");
            if (bytesRead == 0) throw new IOException("Encrypted media file stopped producing data.");
        }
        return buffer.array();
    }

    private static void writeFully(FileChannel channel, ByteBuffer data) throws IOException {
        while (data.hasRemaining()) {
            if (channel.write(data) <= 0) {
                throw new IOException("Decrypted media output stopped accepting data.");
            }
        }
    }

    private static void checkInterrupted(BooleanSupplier isCancelled)
            throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()
                || isCancelled != null && isCancelled.getAsBoolean()) {
            throw new InterruptedIOException("Segmented-GCM media decryption interrupted.");
        }
    }

    private static long blockCount(long logicalLength, int blockBytes) {
        if (logicalLength <= 0L) return 0L;
        return (logicalLength - 1L) / blockBytes + 1L;
    }

    private static int expectedBlockBytes(
            long logicalLength, long blockIndex, int blockBytes) {
        long blockStart;
        try {
            blockStart = Math.multiplyExact(blockIndex, (long) blockBytes);
        } catch (ArithmeticException error) {
            throw new CryptoException("Segmented-GCM logical block offset overflow.", error);
        }
        long remaining = logicalLength - blockStart;
        if (remaining <= 0L) return 0;
        return (int) Math.min(remaining, blockBytes);
    }

    private static boolean matches(byte[] source, int offset, byte[] expected) {
        if (offset < 0 || source.length - offset < expected.length) return false;
        for (int index = 0; index < expected.length; index++) {
            if (source[offset + index] != expected[index]) return false;
        }
        return true;
    }

    private static boolean isZero(byte[] bytes, int offset, int length) {
        for (int index = offset; index < offset + length; index++) {
            if (bytes[index] != 0) return false;
        }
        return true;
    }

    private static boolean isAllZero(byte[] bytes) {
        return isZero(bytes, 0, bytes.length);
    }

    private static int crc32(byte[] bytes, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, offset, length);
        return (int) crc.getValue();
    }

    private static int readInt(byte[] bytes, int offset) {
        return ByteBuffer.wrap(bytes, offset, Integer.BYTES)
                .order(ByteOrder.BIG_ENDIAN).getInt();
    }

    private static final class LogicalState {
        private final int blockBytes;
        private final Map<Long, BlockRef> blocks = new HashMap<>();
        private final List<BlockRef> pending = new ArrayList<>();
        private long logicalLength;
        private long pendingTransactionId;
        private boolean finalSeen;

        private LogicalState(int blockBytes) {
            this.blockBytes = blockBytes;
        }

        private void accept(BlockRef block) {
            RecordHeader record = block.record;
            switch (record.type) {
                case TYPE_DATA -> acceptData(block);
                case TYPE_COMMIT -> acceptCommit(record);
                case TYPE_CHECKPOINT -> acceptCheckpoint(record);
                case TYPE_FINAL -> acceptFinal(record);
                default -> throw new CryptoException("Segmented-GCM record type is unsupported.");
            }
        }

        private void acceptData(BlockRef block) {
            RecordHeader record = block.record;
            if (record.transactionId == 0L) {
                requireNoPendingTransaction();
                long expectedBlockIndex = logicalLength / blockBytes;
                int existingTailBytes = (int) (logicalLength % blockBytes);
                long expectedLength;
                try {
                    expectedLength = Math.addExact(
                            Math.multiplyExact(record.blockIndex, (long) blockBytes),
                            record.plaintextBytes);
                } catch (ArithmeticException error) {
                    throw new CryptoException("Segmented-GCM logical length overflow.", error);
                }
                if (record.blockIndex != expectedBlockIndex
                        || record.plaintextBytes < existingTailBytes
                        || record.logicalLength != expectedLength
                        || record.logicalLength < logicalLength) {
                    throw new CryptoException("Segmented-GCM autocommit DATA is not a tail write.");
                }
                blocks.put(record.blockIndex, block);
                logicalLength = record.logicalLength;
                return;
            }

            if (pending.isEmpty()) {
                if (record.transactionId != record.sequence) {
                    throw new CryptoException("Segmented-GCM transaction ID must match first DATA sequence.");
                }
                pendingTransactionId = record.transactionId;
            } else if (record.transactionId != pendingTransactionId) {
                throw new CryptoException("Segmented-GCM transactions must not interleave.");
            }
            pending.add(block);
        }

        private void acceptCommit(RecordHeader record) {
            if (record.relatedCount == 0) {
                if (!pending.isEmpty() || record.transactionId != record.sequence
                        || record.logicalLength > logicalLength) {
                    throw new CryptoException("Segmented-GCM zero-DATA COMMIT is invalid.");
                }
            } else if (pending.size() != record.relatedCount
                    || pendingTransactionId != record.transactionId) {
                throw new CryptoException("Segmented-GCM COMMIT does not match pending DATA.");
            }

            Map<Long, BlockRef> next = new HashMap<>(blocks);
            for (BlockRef pendingBlock : pending) {
                next.put(pendingBlock.record.blockIndex, pendingBlock);
            }
            trim(next, record.logicalLength);
            validateCoverage(next, record.logicalLength);
            blocks.clear();
            blocks.putAll(next);
            logicalLength = record.logicalLength;
            pending.clear();
            pendingTransactionId = 0L;
        }

        private void acceptCheckpoint(RecordHeader record) {
            requireNoPendingTransaction();
            if (record.logicalLength != logicalLength) {
                throw new CryptoException("Segmented-GCM CHECKPOINT length is invalid.");
            }
            validateCoverage(blocks, logicalLength);
        }

        private void acceptFinal(RecordHeader record) {
            requireNoPendingTransaction();
            if (record.logicalLength != logicalLength || logicalLength <= 0L) {
                throw new CryptoException("Segmented-GCM FINAL length is invalid.");
            }
            validateCoverage(blocks, logicalLength);
            finalSeen = true;
        }

        private void requireNoPendingTransaction() {
            if (!pending.isEmpty() || pendingTransactionId != 0L) {
                throw new CryptoException("Segmented-GCM transaction is missing COMMIT.");
            }
        }

        private void trim(Map<Long, BlockRef> blockMap, long length) {
            long count = blockCount(length, blockBytes);
            blockMap.keySet().removeIf(blockIndex -> blockIndex >= count);
        }

        private void validateCoverage(Map<Long, BlockRef> blockMap, long length) {
            long count = blockCount(length, blockBytes);
            for (long blockIndex = 0L; blockIndex < count; blockIndex++) {
                BlockRef block = blockMap.get(blockIndex);
                int expectedBytes = expectedBlockBytes(length, blockIndex, blockBytes);
                if (block == null || block.record.plaintextBytes < expectedBytes) {
                    throw new CryptoException("Segmented-GCM logical block coverage is invalid: "
                            + blockIndex);
                }
            }
        }
    }

    private record Header(int blockBytes, int kdfIterations, byte[] salt, byte[] encoded) {
    }

    private record RecordHeader(int type, int totalBytes, long sequence,
            long transactionId, long blockIndex, int plaintextBytes,
            int relatedCount, long logicalLength, byte[] nonce, byte[] encoded) {
    }

    private record BlockRef(long recordOffset, RecordHeader record) {
    }
}
