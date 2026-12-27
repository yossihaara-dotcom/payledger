package com.payledger.outbox;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/outbox")
@Tag(name = "Outbox", description = "Transactional Outbox DLQ inspection and manual replay")
public class OutboxController {

    private final OutboxFacade outboxFacade;

    public OutboxController(OutboxFacade outboxFacade) {
        this.outboxFacade = outboxFacade;
    }

    @GetMapping("/dead-letters")
    @Operation(summary = "List outbox events parked in DLQ (status = DEAD)")
    public ResponseEntity<List<OutboxEventDto>> listDeadLetters(
            @RequestParam(defaultValue = "20") int limit
    ) {
        return ResponseEntity.ok(outboxFacade.listDeadLetters(limit));
    }

    @PostMapping("/{eventId}/replay")
    @Operation(summary = "Reset a DEAD outbox event back to PENDING for immediate retry")
    public ResponseEntity<OutboxEventDto> replay(@PathVariable String eventId) {
        return ResponseEntity.ok(outboxFacade.replay(eventId));
    }
}
