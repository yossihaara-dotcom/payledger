package com.payledger.ledger.internal;

import com.payledger.shared.ApiException;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;

final class CursorCodec {

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private CursorCodec() {
    }

    static String encode(Instant createdAt, long id) {
        String raw = createdAt.truncatedTo(ChronoUnit.MICROS) + "|" + id;
        return ENCODER.encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    static DecodedCursor decode(String cursor) {
        try {
            String raw = new String(DECODER.decode(cursor), StandardCharsets.UTF_8);
            int sep = raw.indexOf('|');
            if (sep <= 0 || sep == raw.length() - 1) {
                throw new IllegalArgumentException("Missing separator");
            }
            Instant createdAt = Instant.parse(raw.substring(0, sep)).truncatedTo(ChronoUnit.MICROS);
            long id = Long.parseLong(raw.substring(sep + 1));
            if (id <= 0) {
                throw new IllegalArgumentException("Cursor id must be positive");
            }
            return new DecodedCursor(createdAt, id);
        } catch (RuntimeException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "Invalid pagination cursor", ex);
        }
    }

    record DecodedCursor(Instant createdAt, long id) {
    }
}
