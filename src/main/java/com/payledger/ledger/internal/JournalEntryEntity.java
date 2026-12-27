package com.payledger.ledger.internal;

import com.payledger.ledger.EntryType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "journal_entries")
public class JournalEntryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference_code", nullable = false, length = 64, unique = true)
    private String referenceCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false, length = 30)
    private EntryType entryType;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "reverses_entry_id", unique = true)
    private Long reversesEntryId;

    @Column(name = "description", length = 300)
    private String description;

    @Column(name = "created_at", nullable = false, columnDefinition = "DATETIME(6)")
    private Instant createdAt;

    protected JournalEntryEntity() {
    }

    public JournalEntryEntity(
            String referenceCode,
            EntryType entryType,
            Long reversesEntryId,
            String description,
            Instant createdAt
    ) {
        this.referenceCode = referenceCode;
        this.entryType = entryType;
        this.status = "POSTED";
        this.reversesEntryId = reversesEntryId;
        this.description = description;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public String getReferenceCode() {
        return referenceCode;
    }

    public EntryType getEntryType() {
        return entryType;
    }

    public String getStatus() {
        return status;
    }

    public Long getReversesEntryId() {
        return reversesEntryId;
    }

    public String getDescription() {
        return description;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
