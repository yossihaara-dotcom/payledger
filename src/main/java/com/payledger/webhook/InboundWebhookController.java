package com.payledger.webhook;

import com.payledger.webhook.internal.InboundWebhookService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/webhooks/inbound")
@Tag(name = "Webhooks", description = "HMAC-SHA256 inbound payment webhook ingestion")
public class InboundWebhookController {

    private final InboundWebhookService inboundWebhookService;

    public InboundWebhookController(InboundWebhookService inboundWebhookService) {
        this.inboundWebhookService = inboundWebhookService;
    }

    @PostMapping("/{provider}")
    @Operation(summary = "Receive signed payment webhook (HMAC-SHA256 in X-Signature)")
    public ResponseEntity<InboundWebhookResponse> receive(
            @PathVariable String provider,
            @RequestHeader("X-Signature") String signature,
            @RequestBody String rawBody
    ) {
        return ResponseEntity.ok(inboundWebhookService.handleInbound(provider, signature, rawBody));
    }
}
