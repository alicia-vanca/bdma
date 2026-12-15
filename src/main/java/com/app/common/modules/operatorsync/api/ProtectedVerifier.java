package com.app.common.modules.operatorsync.api;

/**
 * Protected password verifier as defined by XCFG-CTR-001 (never a plaintext PIN).
 * {@link #toString()} masks the value so it never reaches logs.
 *
 * @param scheme verifier scheme and parameters id, fixed at G2
 * @param value  encoded verifier
 */
public record ProtectedVerifier(String scheme, String value) {

    @Override
    public String toString() {
        return "ProtectedVerifier[scheme=" + scheme + ", value=***]";
    }
}
