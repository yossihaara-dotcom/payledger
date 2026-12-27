package com.payledger.webhook.internal;

import com.payledger.outbox.EventPublisher;
import com.payledger.outbox.OutboxEventDto;
import com.payledger.shared.TimeConfig;
import com.payledger.webhook.HmacSigner;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

@Component
public class OutboundWebhookPublisher implements EventPublisher {

    private static final int MAX_SNIPPET_LEN = 480;
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(3);

    private final WebhookEndpointRepository endpointRepository;
    private final WebhookDeliveryRepository deliveryRepository;
    private final MockMerchantWebhookState mockMerchantState;
    private final Clock clock;
    private final HttpClient httpClient;

    public OutboundWebhookPublisher(
            WebhookEndpointRepository endpointRepository,
            WebhookDeliveryRepository deliveryRepository,
            MockMerchantWebhookState mockMerchantState,
            Clock clock
    ) {
        this.endpointRepository = endpointRepository;
        this.deliveryRepository = deliveryRepository;
        this.mockMerchantState = mockMerchantState;
        this.clock = clock;
        this.httpClient = HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).build();
    }

    @Override
    public PublishResult publish(OutboxEventDto event, int attemptNumber) {
        List<WebhookEndpointEntity> endpoints = endpointRepository.findByActiveTrueOrderByIdAsc();
        if (endpoints.isEmpty()) {
            return PublishResult.ok(200, "No active webhook endpoints");
        }

        PublishResult lastResult = PublishResult.ok(200, "Delivered");
        for (WebhookEndpointEntity endpoint : endpoints) {
            long startNanos = System.nanoTime();
            String signature = HmacSigner.signHeader(endpoint.getSigningSecret(), event.payloadJson());
            PublishResult result = dispatchToEndpoint(endpoint, event, signature);
            int durationMs = (int) Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);

            deliveryRepository.save(new WebhookDeliveryEntity(
                    event.eventId(),
                    endpoint.getId(),
                    attemptNumber,
                    result.httpStatus(),
                    truncate(result.message()),
                    durationMs,
                    TimeConfig.nowMicros(clock)
            ));

            if (!result.success()) {
                return result;
            }
            lastResult = result;
        }
        return lastResult;
    }

    private PublishResult dispatchToEndpoint(
            WebhookEndpointEntity endpoint,
            OutboxEventDto event,
            String signature
    ) {
        if (MockMerchantWebhookState.INTERNAL_URL.equals(endpoint.getTargetUrl())) {
            MockMerchantWebhookState.DeliveryOutcome outcome =
                    mockMerchantState.deliver(event.eventId(), signature, event.payloadJson());
            return outcome.accepted()
                    ? PublishResult.ok(outcome.status(), outcome.message())
                    : PublishResult.failed(outcome.status(), outcome.message());
        }

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint.getTargetUrl()))
                    .timeout(HTTP_TIMEOUT)
                    .header("Content-Type", "application/json")
                    .header("X-PayLedger-Event-Id", event.eventId())
                    .header("X-PayLedger-Event-Type", event.eventType())
                    .header("X-PayLedger-Signature", signature)
                    .POST(HttpRequest.BodyPublishers.ofString(event.payloadJson()))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int code = response.statusCode();
            if (code >= 200 && code < 300) {
                return PublishResult.ok(code, truncate(response.body()));
            }
            return PublishResult.failed(code, "HTTP " + code + ": " + truncate(response.body()));
        } catch (IOException ex) {
            return PublishResult.failed(null, "I/O error: " + ex.getMessage());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return PublishResult.failed(null, "Interrupted while delivering webhook");
        }
    }

    private String truncate(String s) {
        if (s == null || s.isBlank()) {
            return "";
        }
        return s.length() <= MAX_SNIPPET_LEN ? s : s.substring(0, MAX_SNIPPET_LEN);
    }
}
