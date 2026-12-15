package com.app.common.modules.operatorsync.api;

import java.time.Instant;

/**
 * Operator profile fields that are synced, following the allowlist of XCFG-CTR-001; final names are fixed at G2.
 *
 * @param username     optional, kept separate from {@code file_user_id}
 * @param displayName  required display name
 * @param role         BDMA role; DCAM-263 uses it to refuse Admin and {@code DEV} before Push and never sends it
 *                     to a camera (not part of the camera envelope)
 * @param status       lifecycle state
 * @param tombstonedAt set exactly when {@code status == TOMBSTONED}
 */
public record OperatorProfile(
        String username,
        String displayName,
        String role,
        OperatorStatus status,
        Instant tombstonedAt) {
}
