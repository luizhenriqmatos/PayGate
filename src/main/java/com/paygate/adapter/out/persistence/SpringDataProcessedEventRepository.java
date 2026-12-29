package com.paygate.adapter.out.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

interface SpringDataProcessedEventRepository extends JpaRepository<ProcessedEventEntity, String> {
}
