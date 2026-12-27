package com.payledger.webhook.internal;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Component
public class MockMerchantWebhookState {

    public static final String INTERNAL_URL = "internal://mock-merchant";
    public static final String MOCK_MERCHANT_ID = "mock-merchant";

    private final AtomicBoolean failMode = new AtomicBoolean(false);
    private final AtomicInteger acceptedCount = new AtomicInteger(0);
    private final AtomicInteger failedCount = new AtomicInteger(0);
    private final CopyOnWriteArrayList<String> acceptedEventIds = new CopyOnWriteArrayList<>();

    public DeliveryOutcome deliver(String eventId, String signature, String payload) {
        if (failMode.get()) {
            failedCount.incrementAndGet();
            return new DeliveryOutcome(false, 500, "Simulated merchant 500 error");
        }
        acceptedCount.incrementAndGet();
        if (eventId != null) {
            acceptedEventIds.add(eventId);
        }
        return new DeliveryOutcome(true, 200, "Accepted by internal mock merchant");
    }

    public void setFailMode(boolean enabled) {
        failMode.set(enabled);
    }

    public boolean isFailMode() {
        return failMode.get();
    }

    public int getAcceptedCount() {
        return acceptedCount.get();
    }

    public int getFailedCount() {
        return failedCount.get();
    }

    public List<String> getAcceptedEventIds() {
        return List.copyOf(acceptedEventIds);
    }

    public void reset() {
        failMode.set(false);
        acceptedCount.set(0);
        failedCount.set(0);
        acceptedEventIds.clear();
    }

    public record DeliveryOutcome(boolean accepted, int status, String message) {
    }
}
