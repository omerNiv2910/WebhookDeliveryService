package com.omerniv.webhookdelivery.delivery;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Signs a delivery, so that its subscriber can check who sent it and that it was not changed. */
final class PayloadSigner {

    private static final String ALGORITHM = "HmacSHA256";

    private PayloadSigner() {
    }

    /**
     * Returns the signature header's value: an HMAC of the event id, a newline and the payload.
     * The id is included so that a signed payload cannot be replayed under another id.
     */
    static String sign(String secret, String eventId, byte[] payload) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            mac.update((eventId + "\n").getBytes(StandardCharsets.UTF_8));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(payload));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot sign event " + eventId, e);
        }
    }
}
