package com.payledger;

import com.payledger.account.AccountDto;
import com.payledger.account.AccountFacade;
import com.payledger.account.AccountType;
import com.payledger.account.CreateAccountRequest;
import com.payledger.ledger.LedgerFacade;
import com.payledger.ledger.ReconcileResponse;
import com.payledger.outbox.OutboxEventDto;
import com.payledger.outbox.OutboxFacade;
import com.payledger.outbox.OutboxStatus;
import com.payledger.shared.ApiException;
import com.payledger.transfer.DepositRequest;
import com.payledger.transfer.TransferFacade;
import com.payledger.transfer.TransferResponse;
import com.payledger.webhook.HmacSigner;
import com.payledger.webhook.InboundWebhookResponse;
import com.payledger.webhook.internal.InboundWebhookService;
import com.payledger.webhook.internal.MockMerchantWebhookState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class OutboxWebhookAndReconcileIntegrationTests {

    @Autowired
    private AccountFacade accountFacade;

    @Autowired
    private TransferFacade transferFacade;

    @Autowired
    private LedgerFacade ledgerFacade;

    @Autowired
    private OutboxFacade outboxFacade;

    @Autowired
    private InboundWebhookService inboundWebhookService;

    @Autowired
    private MockMerchantWebhookState mockMerchantState;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    @Value("${payledger.webhook.inbound-secret}")
    private String inboundSecret;

    @BeforeEach
    void resetState() {
        mockMerchantState.reset();
        // Flush any leftover PENDING outbox events created by other test classes so this test is isolated
        jdbcTemplate.update("UPDATE outbox_events SET status = 'PUBLISHED' WHERE status = 'PENDING'");
    }

    @Test
    void outboxRetriesWithBackoffMovesToDlqAndPublishesAfterReplay() {
        String s = UUID.randomUUID().toString().substring(0, 8);
        AccountDto wallet = accountFacade.createUserWallet(
                new CreateAccountRequest("OBX_W_" + s, "obx-" + s, AccountType.USER_WALLET, "VND")
        );

        mockMerchantState.setFailMode(true);
        TransferResponse dep = transferFacade.deposit(
                "obx-dep-" + s, new DepositRequest(wallet.id(), 20_000L, "outbox test")
        ).body();

        String eventId = jdbcTemplate.queryForObject(
                "SELECT event_id FROM outbox_events WHERE aggregate_id = ? LIMIT 1",
                String.class, String.valueOf(dep.entryId())
        );
        assertThat(eventId).isNotBlank();

        // Exhaust all 5 attempts by forcing next_attempt_at back into the past (UTC, matching app Clock)
        for (int attempt = 1; attempt <= 5; attempt++) {
            jdbcTemplate.update(
                    "UPDATE outbox_events SET next_attempt_at = ? WHERE event_id = ?",
                    Timestamp.from(Instant.now(clock).minusSeconds(1)), eventId
            );
            int processed = outboxFacade.processDueEvents(10);
            assertThat(processed).isEqualTo(1);
        }

        // Must now be parked in DLQ (DEAD) with 5 recorded delivery attempts
        List<OutboxEventDto> deadLetters = outboxFacade.listDeadLetters(20);
        assertThat(deadLetters).anyMatch(e -> e.eventId().equals(eventId) && e.status() == OutboxStatus.DEAD && e.attemptCount() == 5);
        Integer deliveryCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM webhook_deliveries WHERE event_id = ?",
                Integer.class, eventId
        );
        assertThat(deliveryCount).isEqualTo(5);

        // Recover merchant endpoint & replay manually from DLQ
        mockMerchantState.setFailMode(false);
        OutboxEventDto replayed = outboxFacade.replay(eventId);
        assertThat(replayed.status()).isEqualTo(OutboxStatus.PENDING);
        assertThat(replayed.attemptCount()).isZero();

        jdbcTemplate.update(
                "UPDATE outbox_events SET next_attempt_at = ? WHERE event_id = ?",
                Timestamp.from(Instant.now(clock).minusSeconds(1)), eventId
        );
        outboxFacade.processDueEvents(10);

        String finalStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM outbox_events WHERE event_id = ?",
                String.class, eventId
        );
        assertThat(finalStatus).isEqualTo("PUBLISHED");
        assertThat(mockMerchantState.getAcceptedEventIds()).contains(eventId);
    }

    @Test
    void inboundWebhookVerifiesHmacDeduplicatesAndKeepsLedgerBalanced() {
        String s = UUID.randomUUID().toString().substring(0, 8);
        AccountDto wallet = accountFacade.createUserWallet(
                new CreateAccountRequest("WH_W_" + s, "wh-" + s, AccountType.USER_WALLET, "VND")
        );

        String txId = "mock_tx_" + s;
        String rawBody = "{\"transactionId\":\"" + txId + "\",\"accountId\":" + wallet.id() + ",\"amountMinor\":75000}";

        // Invalid signature -> 401
        assertThatThrownBy(() -> inboundWebhookService.handleInbound("mockpay", "sha256=deadbeef", rawBody))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(api.getCode()).isEqualTo("INVALID_WEBHOOK_SIGNATURE");
                });

        String validSig = HmacSigner.signHeader(inboundSecret, rawBody);
        InboundWebhookResponse first = inboundWebhookService.handleInbound("mockpay", validSig, rawBody);
        InboundWebhookResponse dup = inboundWebhookService.handleInbound("mockpay", validSig, rawBody);

        assertThat(first.status()).isEqualTo("ACCEPTED");
        assertThat(first.duplicate()).isFalse();
        assertThat(dup.status()).isEqualTo("DUPLICATE");
        assertThat(dup.duplicate()).isTrue();
        assertThat(accountFacade.getById(wallet.id()).balanceMinor()).isEqualTo(75_000L);

        // Full ledger audit invariant
        ReconcileResponse reconcile = ledgerFacade.reconcile();
        assertThat(reconcile.balanced()).isTrue();
        assertThat(reconcile.unbalancedEntryCount()).isZero();
        assertThat(reconcile.mismatchedAccountCount()).isZero();
    }
}
