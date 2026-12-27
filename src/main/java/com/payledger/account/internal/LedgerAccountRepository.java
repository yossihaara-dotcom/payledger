package com.payledger.account.internal;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface LedgerAccountRepository extends JpaRepository<LedgerAccountEntity, Long> {

    Optional<LedgerAccountEntity> findByCode(String code);

    boolean existsByCode(String code);

    // Native SQL ensures portable "ORDER BY id ASC FOR UPDATE" on both MariaDB 10.4 and MySQL 8.4
    // (Hibernate 7 emits "FOR UPDATE OF alias" under MySQLDialect, which MariaDB 10.4 rejects).
    @Query(
            value = "SELECT * FROM ledger_accounts WHERE id IN (:ids) ORDER BY id ASC FOR UPDATE",
            nativeQuery = true
    )
    List<LedgerAccountEntity> findAllByIdInForUpdateOrdered(@Param("ids") Collection<Long> ids);
}
