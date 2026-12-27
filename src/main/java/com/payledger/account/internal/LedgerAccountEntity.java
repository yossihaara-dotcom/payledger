package com.payledger.account.internal;

import com.payledger.account.AccountStatus;
import com.payledger.account.AccountType;
import com.payledger.shared.ApiException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.springframework.http.HttpStatus;

import java.time.Instant;

@Entity
@Table(name = "ledger_accounts")
public class LedgerAccountEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "code", nullable = false, length = 64, unique = true)
    private String code;

    @Column(name = "owner_id", length = 64)
    private String ownerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, length = 30)
    private AccountType accountType;

    @Column(name = "currency", nullable = false, columnDefinition = "CHAR(3)")
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AccountStatus status;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME(6)")
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false, columnDefinition = "DATETIME(6)")
    private Instant updatedAt;

    protected LedgerAccountEntity() {
    }

    public LedgerAccountEntity(
            String code,
            String ownerId,
            AccountType accountType,
            String currency,
            Instant now
    ) {
        this.code = code;
        this.ownerId = ownerId;
        this.accountType = accountType;
        this.currency = currency;
        this.status = AccountStatus.ACTIVE;
        this.balanceMinor = 0L;
        this.version = 0L;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void applyNetDelta(long netDeltaMinor, Instant now) {
        if (this.status != AccountStatus.ACTIVE) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ACCOUNT_NOT_ACTIVE",
                    "Account " + this.id + " is not active (status=" + this.status + ")"
            );
        }
        long nextBalance = Math.addExact(this.balanceMinor, netDeltaMinor);
        if (!this.accountType.allowsNegativeBalance() && nextBalance < 0) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "INSUFFICIENT_FUNDS",
                    "Insufficient funds in account " + this.id
            );
        }
        this.balanceMinor = nextBalance;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public AccountType getAccountType() {
        return accountType;
    }

    public String getCurrency() {
        return currency;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public long getBalanceMinor() {
        return balanceMinor;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
