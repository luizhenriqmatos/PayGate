package com.paygate.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.springframework.data.domain.Persistable;

import java.time.Instant;

@Entity
@Table(name = "processed_events")
public class ProcessedEventEntity implements Persistable<String> {

    @Id
    @Column(name = "event_id", length = 64)
    private String eventId;

    @Column(name = "payment_id", nullable = false, length = 64)
    private String paymentId;

    @Column(name = "event_type", nullable = false, length = 40)
    private String eventType;

    @Column(name = "processed_at", nullable = false)
    private Instant processedAt;

    protected ProcessedEventEntity() {
    }

    ProcessedEventEntity(String eventId, String paymentId, String eventType, Instant processedAt) {
        this.eventId = eventId;
        this.paymentId = paymentId;
        this.eventType = eventType;
        this.processedAt = processedAt;
    }

    @Override
    public String getId() {
        return eventId;
    }

    /** Always insert (never merge): a second insert of the same event id must fail loudly. */
    @Override
    public boolean isNew() {
        return true;
    }
}
