package com.payledger.ledger.internal;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface JournalEntryRepository extends JpaRepository<JournalEntryEntity, Long> {

    Optional<JournalEntryEntity> findByReferenceCode(String referenceCode);

    boolean existsByReferenceCode(String referenceCode);

    boolean existsByReversesEntryId(Long reversesEntryId);
}
