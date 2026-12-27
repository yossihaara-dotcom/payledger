package com.payledger.outbox.internal;

import com.payledger.outbox.OutboxFacade;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "payledger.outbox.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelayScheduler {

    private final OutboxFacade outboxFacade;

    public OutboxRelayScheduler(OutboxFacade outboxFacade) {
        this.outboxFacade = outboxFacade;
    }

    @Scheduled(fixedDelayString = "${payledger.outbox.poll-ms:5000}")
    public void pollAndPublish() {
        outboxFacade.processDueEvents(20);
    }
}
