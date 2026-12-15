package com.app.common.modules.operatorsync.api;

import com.app.common.dtos.FileInfo;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared rules for {@code file_user_id}, the OPERATOR_TOKEN in
 * {@code DCAM_<DEVICE_TOKEN>_<OPERATOR_TOKEN>_YYYYMMDD_HHMMSS.<ext>} (XCFG-CTR-001 §2.1).
 * {@link #normalize(String)} reads the token of a {@code DCAM_*} media filename, so the media import path
 * and the owner lookup read it the same way. {@link #isReservedToken(String)} also checks the
 * {@code file_user_id} of an Operator profile received from a camera, after that value has matched
 * {@code ^[A-Z0-9]{6}$} exactly without normalizing. Neither applies to {@code DSJ_*} usernames.
 * {@link #ownerTokenOf(String)} gives the {@code files.owner_token} of any media filename.
 */
public final class OperatorTokens {

    /**
     * 6 ASCII letters or digits, with only ASCII whitespace around them. Checked before upper-casing, because
     * upper-casing turns some non-ASCII letters into ASCII, and {@link String#trim()} would also drop control
     * characters such as NUL.
     */
    private static final Pattern FORMAT = Pattern.compile("^\\s*([A-Za-z0-9]{6})\\s*$");

    /** Prefixes never issued to an Operator (XCFG-CTR-001 §2.1). */
    private static final List<String> RESERVED_PREFIXES = List.of("B01", "EMR", "SYS", "NOU", "000");

    private OperatorTokens() {
    }

    /** Upper-cased token without surrounding ASCII whitespace, or empty when it is not exactly 6 ASCII letters or digits. */
    public static Optional<String> normalize(String token) {
        if (token == null) {
            return Optional.empty();
        }
        Matcher matcher = FORMAT.matcher(token);
        return matcher.matches()
                ? Optional.of(matcher.group(1).toUpperCase(Locale.ROOT))
                : Optional.empty();
    }

    /**
     * {@code true} when the normalized token has a reserved prefix. A value that is not a valid
     * token, such as {@code sysadmin}, is never reserved.
     */
    public static boolean isReservedToken(String token) {
        return normalize(token)
                .map(t -> RESERVED_PREFIXES.stream().anyMatch(t::startsWith))
                .orElse(false);
    }

    /**
     * Value stored in {@code files.owner_token}, or empty when the filename does not pass {@link FileInfo#parse}.
     * {@code DCAM_*}: the {@link #normalize(String) normalized} token, reserved ones included (they still label the
     * file). {@code DSJ_*}: the username, trimmed and upper-cased with {@link Locale#ROOT}, empty when blank.
     * The media import path and the V7_2_1 backfill both use this, so the stored values match.
     */
    public static Optional<String> ownerTokenOf(String fileName) {
        FileInfo info = FileInfo.parse(fileName);
        if (info == null) {
            return Optional.empty();
        }
        if (fileName.startsWith("DCAM_")) {
            return normalize(info.username());
        }
        String username = info.username().trim().toUpperCase(Locale.ROOT);
        return username.isEmpty() ? Optional.empty() : Optional.of(username);
    }
}
