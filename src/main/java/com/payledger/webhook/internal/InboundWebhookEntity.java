package com.payledger.webhook.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "inbound_webhooks")
public class InboundWebhookEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "provider", nullable = false, length = 40)
    private String provider;

    @Column(name = "provider_tx_id", nullable = false, length = 128)
    private String providerTxId;

    @Column(name = "payload_hash", nullable = false, columnDefinition = "CHAR(64)")
    private String payloadHash;

    @Column(name = "signature_valid", nullable = false, columnDefinition = "TINYINT(1)")
    private boolean signatureValid;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "received_at", nullable = false, columnDefinition = "DATETIME(6)")
    private Instant receivedAt;

    protected InboundWebhookEntity() {
    }

    public InboundWebhookEntity(
            String provider,
            String providerTxId,
            String payloadHash,
            boolean signatureValid,
            String status,
            Instant receivedAt
    ) {
        this.provider = provider;
        this.providerTxId = providerTxId;
        this.payloadHash = payloadHash;
        this.signatureValid = signatureValid;
        this.status = status;
        this.receivedAt = receivedAt;
    }

    public Long getId() {
        return id;
    }
}
