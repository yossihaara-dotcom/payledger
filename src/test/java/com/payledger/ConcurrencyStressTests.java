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
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class ConcurrencyStressTests {

    @Autowired
    private AccountFacade accountFacade;

    @Autowired
    private TransferFacade transferFacade;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void bidirectionalTransfersUnder20ThreadsProduceZeroDeadlocksAndConserveTotal() throws Exception {
        String s = UUID.randomUUID().toString().substring(0, 8);
        AccountDto a = accountFacade.createUserWallet(
                new CreateAccountRequest("STR_DL_A_" + s, "a-" + s, AccountType.USER_WALLET, "VND")
        );
        AccountDto b = accountFacade.createUserWallet(
                new CreateAccountRequest("STR_DL_B_" + s, "b-" + s, AccountType.USER_WALLET, "VND")
        );

        transferFacade.deposit("dl-seed-a-" + s, new DepositRequest(a.id(), 500_000L, "seed A"));
        transferFacade.deposit("dl-seed-b-" + s, new DepositRequest(b.id(), 500_000L, "seed B"));

        int threads = 20;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger();
        List<Throwable> errors = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        long from = (idx % 2 == 0) ? a.id() : b.id();
                        long to = (idx % 2 == 0) ? b.id() : a.id();
                        transferFacade.transfer(
                                "dl-trf-" + s + "-" + idx,
                                new TransferRequest(from, to, 1_000L, 0L, "bidir-" + idx)
                        );
                        successCount.incrementAndGet();
                    } catch (Throwable t) {
                        synchronized (errors) {
                            errors.add(t);
                        }
                    }
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }

        assertThat(errors).isEmpty();
        assertThat(successCount.get()).isEqualTo(threads);
        long finalA = accountFacade.getById(a.id()).balanceMinor();
        long finalB = accountFacade.getById(b.id()).balanceMinor();
        assertThat(finalA + finalB).isEqualTo(1_000_000L);
    }

    @Test
    void duplicateIdempotencyKeyAcross20ConcurrentThreadsCreatesExactlyOneEntry() throws Exception {
        String s = UUID.randomUUID().toString().substring(0, 8);
        AccountDto a = accountFacade.createUserWallet(
                new CreateAccountRequest("STR_IDEM_A_" + s, "a-" + s, AccountType.USER_WALLET, "VND")
        );
        AccountDto b = accountFacade.createUserWallet(
                new CreateAccountRequest("STR_IDEM_B_" + s, "b-" + s, AccountType.USER_WALLET, "VND")
        );
        transferFacade.deposit("idem-seed-" + s, new DepositRequest(a.id(), 100_000L, "seed"));

        String sharedKey = "shared-idem-key-" + s;
        TransferRequest req = new TransferRequest(a.id(), b.id(), 25_000L, 0L, "stampede");

        int threads = 20;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger primaryCreated = new AtomicInteger();
        AtomicInteger replayed = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        Set<Long> entryIds = ConcurrentHashMap.newKeySet();
        List<Throwable> unexpected = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        IdempotencyResult<TransferResponse> res = transferFacade.transfer(sharedKey, req);
                        entryIds.add(res.body().entryId());
                        if (res.replayed()) {
                            replayed.incrementAndGet();
                        } else {
                            primaryCreated.incrementAndGet();
                        }
                    } catch (ApiException ex) {
                        if ("IDEMPOTENCY_CONFLICT".equals(ex.getCode())) {
                            conflicts.incrementAndGet();
                        } else {
                            synchronized (unexpected) {
                                unexpected.add(ex);
                            }
                        }
                    } catch (Throwable t) {
                        synchronized (unexpected) {
                            unexpected.add(t);
                        }
                    }
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }

        assertThat(unexpected).isEmpty();
        assertThat(primaryCreated.get()).isEqualTo(1);
        assertThat(entryIds).hasSize(1);
        assertThat(primaryCreated.get() + replayed.get() + conflicts.get()).isEqualTo(threads);
        assertThat(accountFacade.getById(a.id()).balanceMinor()).isEqualTo(75_000L);
        assertThat(accountFacade.getById(b.id()).balanceMinor()).isEqualTo(25_000L);
    }

    @Test
    void thirtyConcurrentWithdrawalsAllowExactlyFiveAndNeverGoNegative() throws Exception {
        String s = UUID.randomUUID().toString().substring(0, 8);
        AccountDto a = accountFacade.createUserWallet(
                new CreateAccountRequest("STR_OV_A_" + s, "a-" + s, AccountType.USER_WALLET, "VND")
        );
        AccountDto b = accountFacade.createUserWallet(
                new CreateAccountRequest("STR_OV_B_" + s, "b-" + s, AccountType.USER_WALLET, "VND")
        );
        transferFacade.deposit("ov-seed-" + s, new DepositRequest(a.id(), 50_000L, "seed 50k"));

        int threads = 30;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger succeeded = new AtomicInteger();
        AtomicInteger insufficient = new AtomicInteger();
        List<Throwable> unexpected = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        start.await();
                        transferFacade.transfer(
                                "ov-key-" + s + "-" + idx,
                                new TransferRequest(a.id(), b.id(), 10_000L, 0L, "race-" + idx)
                        );
                        succeeded.incrementAndGet();
                    } catch (ApiException ex) {
                        if ("INSUFFICIENT_FUNDS".equals(ex.getCode())) {
                            insufficient.incrementAndGet();
                        } else {
                            synchronized (unexpected) {
                                unexpected.add(ex);
                            }
                        }
                    } catch (Throwable t) {
                        synchronized (unexpected) {
                            unexpected.add(t);
                        }
                    }
                }));
            }
            ready.await();
            start.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }

        assertThat(unexpected).isEmpty();
        assertThat(succeeded.get()).isEqualTo(5);
        assertThat(insufficient.get()).isEqualTo(25);
        assertThat(accountFacade.getById(a.id()).balanceMinor()).isEqualTo(0L);
        assertThat(accountFacade.getById(b.id()).balanceMinor()).isEqualTo(50_000L);

        Integer unbalanced = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT entry_id
                    FROM journal_lines
                    GROUP BY entry_id
                    HAVING SUM(CASE WHEN direction = 'DEBIT' THEN amount_minor ELSE 0 END)
                        <> SUM(CASE WHEN direction = 'CREDIT' THEN amount_minor ELSE 0 END)
                ) t
                """, Integer.class);
        assertThat(unbalanced).isZero();
    }
}
