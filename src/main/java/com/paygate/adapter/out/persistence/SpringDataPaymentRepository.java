package com.paygate.adapter.out.persistence;

import com.paygate.domain.model.PaymentStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

interface SpringDataPaymentRepository extends JpaRepository<PaymentEntity, String> {

    Optional<PaymentEntity> findByIdempotencyKey(String idempotencyKey);

    @Query(value="""
            select p.* from payments p
            where p.status = :status and p.updated_at < :updatedBefore
            and not exists (select 1 from payment_outbox o where o.payment_id=p.id and o.sent_at is null)
            order by p.updated_at asc
            """, nativeQuery=true)
    List<PaymentEntity> findStuck(@Param("status") String status,
                                  @Param("updatedBefore") Instant updatedBefore,
                                  Pageable pageable);
}
