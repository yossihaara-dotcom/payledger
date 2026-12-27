package com.payledger;

import com.payledger.account.AccountDto;
import com.payledger.account.AccountFacade;
import com.payledger.account.AccountType;
import com.payledger.account.CreateAccountRequest;
import com.payledger.idempotency.IdempotencyResult;
import com.payledger.shared.ApiException;
import com.payledger.transfer.DepositRequest;
import com.payledger.transfer.TransferFacade;
import com.payledger.transfer.TransferRequest;
import com.payledger.transfer.TransferResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class TransferAndIdempotencyIntegrationTests {

    @Autowired
    private AccountFacade accountFacade;

    @Autowired
    private TransferFacade transferFacade;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void idempotentDepositReplaysAndRejectsPayloadMismatchWith422() {
        String s = UUID.randomUUID().toString().substring(0, 8);
        AccountDto wallet = accountFacade.createUserWallet(
                new CreateAccountRequest("IDEM_W_" + s, "u-" + s, AccountType.USER_WALLET, "VND")
        );

        String key = "dep-key-" + s;
        IdempotencyResult<TransferResponse> first = transferFacade.deposit(
                key, new DepositRequest(wallet.id(), 50_000L, "Topup")
        );
        IdempotencyResult<TransferResponse> second = transferFacade.deposit(
                key, new DepositRequest(wallet.id(), 50_000L, "Topup")
        );

        assertThat(first.replayed()).isFalse();
        assertThat(first.status()).isEqualTo(201);
        assertThat(second.replayed()).isTrue();
        assertThat(second.body().entryId()).isEqualTo(first.body().entryId());
        assertThat(accountFacade.getById(wallet.id()).balanceMinor()).isEqualTo(50_000L);

        // Same key with DIFFERENT payload must return 422 IDEMPOTENCY_KEY_REUSED
        assertThatThrownBy(() -> transferFacade.deposit(
                key, new DepositRequest(wallet.id(), 99_000L, "Topup")
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(api.getCode()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
                });
    }

    @Test
    void refundCreatesImmutableReversalAndPreventsDoubleRefund() {
        String s = UUID.randomUUID().toString().substring(0, 8);
        AccountDto alice = accountFacade.createUserWallet(
                new CreateAccountRequest("RFD_A_" + s, "alice-" + s, AccountType.USER_WALLET, "VND")
        );
        AccountDto bob = accountFacade.createUserWallet(
                new CreateAccountRequest("RFD_B_" + s, "bob-" + s, AccountType.USER_WALLET, "VND")
        );
        long feesBefore = accountFacade.getByCode(AccountFacade.SYSTEM_FEES_CODE).balanceMinor();

        transferFacade.deposit("dep-rfd-" + s, new DepositRequest(alice.id(), 100_000L, "Seed"));

        TransferResponse trf = transferFacade.transfer(
                "trf-rfd-" + s,
                new TransferRequest(alice.id(), bob.id(), 40_000L, 2_000L, "Payment")
        ).body();

        assertThat(accountFacade.getById(alice.id()).balanceMinor()).isEqualTo(58_000L);
        assertThat(accountFacade.getById(bob.id()).balanceMinor()).isEqualTo(40_000L);
        assertThat(accountFacade.getByCode(AccountFacade.SYSTEM_FEES_CODE).balanceMinor()).isEqualTo(feesBefore + 2_000L);

        // Refund the transfer (reversal restores Alice, Bob, and SYS_FEES)
        TransferResponse refund = transferFacade.refund("rfd-1-" + s, trf.entryId()).body();
        assertThat(refund.entryId()).isNotEqualTo(trf.entryId());
        assertThat(accountFacade.getById(alice.id()).balanceMinor()).isEqualTo(100_000L);
        assertThat(accountFacade.getById(bob.id()).balanceMinor()).isEqualTo(0L);
        assertThat(accountFacade.getByCode(AccountFacade.SYSTEM_FEES_CODE).balanceMinor()).isEqualTo(feesBefore);

        // Second refund with a NEW key must fail with 409 ENTRY_ALREADY_REVERSED
        assertThatThrownBy(() -> transferFacade.refund("rfd-2-" + s, trf.entryId()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getCode()).isEqualTo("ENTRY_ALREADY_REVERSED");
                });

        // Clean domain rollback releases claim (self-transfer rejected cleanly)
        String badKey = "self-trf-" + s;
        assertThatThrownBy(() -> transferFacade.transfer(
                badKey, new TransferRequest(alice.id(), alice.id(), 1_000L, 0L, "self")
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getCode()).isEqualTo("SELF_TRANSFER_NOT_ALLOWED"));

        Integer stuckCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_keys WHERE idempotency_key = ?",
                Integer.class, badKey
        );
        assertThat(stuckCount).isZero();
    }
}
