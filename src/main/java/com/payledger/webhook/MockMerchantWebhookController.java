package com.payledger.webhook;

import com.payledger.webhook.internal.MockMerchantWebhookState;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/mock/merchant")
@Tag(name = "Mock Merchant", description = "Internal mock endpoint to demo outbox retry, DLQ, and replay")
public class MockMerchantWebhookController {

    private final MockMerchantWebhookState state;

    public MockMerchantWebhookController(MockMerchantWebhookState state) {
        this.state = state;
    }

    @PostMapping("/webhook")
    @Operation(summary = "Internal mock merchant webhook receiver")
    public ResponseEntity<Map<String, Object>> receive(
            @RequestHeader(value = "X-PayLedger-Event-Id", required = false) String eventId,
            @RequestHeader(value = "X-PayLedger-Signature", required = false) String signature,
            @RequestBody String payload
    ) {
        MockMerchantWebhookState.DeliveryOutcome outcome = state.deliver(eventId, signature, payload);
        return ResponseEntity.status(outcome.status())
                .body(Map.of("ok", outcome.accepted(), "message", outcome.message()));
    }

    @PostMapping("/fail-mode")
    @Operation(summary = "Toggle simulated 500 errors for outbound webhook demos")
    public ResponseEntity<Map<String, Object>> setFailMode(@RequestParam boolean enabled) {
        state.setFailMode(enabled);
        return ResponseEntity.ok(Map.of("failMode", enabled));
    }

    @GetMapping("/stats")
    @Operation(summary = "Inspect mock merchant delivery stats")
    public ResponseEntity<Map<String, Object>> stats() {
        return ResponseEntity.ok(Map.of(
                "failMode", state.isFailMode(),
                "acceptedCount", state.getAcceptedCount(),
                "failedCount", state.getFailedCount()
        ));
    }
}
