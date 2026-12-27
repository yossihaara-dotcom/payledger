package com.payledger.webhook.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "webhook_deliveries")
public class WebhookDeliveryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false, length = 64)
    private String eventId;

    @Column(name = "endpoint_id", nullable = false)
    private long endpointId;

    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @Column(name = "http_status")
    private Integer httpStatus;

    @Column(name = "response_snippet", length = 500)
    private String responseSnippet;

    @Column(name = "duration_ms", nullable = false)
    private int durationMs;

    @Column(name = "delivered_at", nullable = false, columnDefinition = "DATETIME(6)")
    private Instant deliveredAt;

    protected WebhookDeliveryEntity() {
    }

    public WebhookDeliveryEntity(
            String eventId,
            long endpointId,
            int attemptNumber,
            Integer httpStatus,
            String responseSnippet,
            int durationMs,
            Instant deliveredAt
    ) {
        this.eventId = eventId;
        this.endpointId = endpointId;
        this.attemptNumber = attemptNumber;
        this.httpStatus = httpStatus;
        this.responseSnippet = responseSnippet;
        this.durationMs = durationMs;
        this.deliveredAt = deliveredAt;
    }
}
