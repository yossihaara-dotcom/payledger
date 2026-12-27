package com.payledger.webhook.internal;

import com.payledger.idempotency.IdempotencyResult;
import com.payledger.shared.ApiException;
import com.payledger.shared.TimeConfig;
import com.payledger.transfer.DepositRequest;
import com.payledger.transfer.TransferFacade;
import com.payledger.transfer.TransferResponse;
import com.payledger.webhook.HmacSigner;
import com.payledger.webhook.InboundWebhookRequest;
import com.payledger.webhook.InboundWebhookResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.HexFormat;

@Service
public class InboundWebhookService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final TransferFacade transferFacade;
    private final String inboundSecret;
    private final Clock clock;

    public InboundWebhookService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            TransferFacade transferFacade,
            @Value("${payledger.webhook.inbound-secret}") String inboundSecret,
            Clock clock
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.transferFacade = transferFacade;
        this.inboundSecret = inboundSecret;
        this.clock = clock;
    }

    public InboundWebhookResponse handleInbound(String provider, String signature, String rawBody) {
        if (!HmacSigner.verifyConstantTime(inboundSecret, rawBody, signature)) {
            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "INVALID_WEBHOOK_SIGNATURE",
                    "Invalid HMAC-SHA256 webhook signature"
            );
        }

        InboundWebhookRequest req = parsePayload(rawBody);
        if (req.transactionId() == null || req.transactionId().isBlank()
                || req.accountId() == null || req.amountMinor() == null || req.amountMinor() <= 0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_WEBHOOK_PAYLOAD",
                    "transactionId, accountId, and positive amountMinor are required"
            );
        }

        String normalizedProvider = provider.trim().toLowerCase();
        String txId = req.transactionId().trim();
        String payloadHash = sha256(rawBody);

        boolean firstSeen = recordInboundReceipt(normalizedProvider, txId, payloadHash);
        if (!firstSeen) {
            return new InboundWebhookResponse("DUPLICATE", normalizedProvider, txId, null, true);
        }

        String idempotencyKey = "wh:" + normalizedProvider + ":" + txId;
        IdempotencyResult<TransferResponse> depositResult;
        try {
            depositResult = transferFacade.deposit(
                    idempotencyKey,
                    new DepositRequest(
                            req.accountId(),
                            req.amountMinor(),
                            req.description() != null ? req.description() : "Webhook deposit " + txId
                    )
            );
        } catch (RuntimeException ex) {
            jdbcTemplate.update(
                    "DELETE FROM inbound_webhooks WHERE provider = ? AND provider_tx_id = ?",
                    normalizedProvider, txId
            );
            throw ex;
        }
        return new InboundWebhookResponse(
                "ACCEPTED",
                normalizedProvider,
                txId,
                depositResult.body().entryId(),
                depositResult.replayed()
        );
    }

    private boolean recordInboundReceipt(String provider, String txId, String payloadHash) {
        try {
            int inserted = jdbcTemplate.update("""
                    INSERT INTO inbound_webhooks
                        (provider, provider_tx_id, payload_hash, signature_valid, status, received_at)
                    VALUES (?, ?, ?, 1, 'ACCEPTED', ?)
                    """, provider, txId, payloadHash, Timestamp.from(TimeConfig.nowMicros(clock)));
            return inserted == 1;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }

    private InboundWebhookRequest parsePayload(String rawBody) {
        try {
            return objectMapper.readValue(rawBody, InboundWebhookRequest.class);
        } catch (RuntimeException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_WEBHOOK_JSON", "Malformed JSON webhook body", ex);
        }
    }

    private String sha256(String body) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(body.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
