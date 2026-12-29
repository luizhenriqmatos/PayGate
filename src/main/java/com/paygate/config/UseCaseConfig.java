package com.paygate.config;

import com.paygate.application.port.out.BankGateway;
import com.paygate.application.port.out.PaymentEventPublisher;
import com.paygate.application.port.out.PaymentMetrics;
import com.paygate.application.port.out.PaymentRepository;
import com.paygate.application.service.IdGenerator;
import com.paygate.application.service.PaymentService;
import com.paygate.application.service.RecoveryPolicy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

/** Wires the framework-free core to its adapters. */
@Configuration
@EnableScheduling
class UseCaseConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator idGenerator() {
        return IdGenerator.random();
    }

    @Bean
    PaymentService paymentService(PaymentRepository repository, PaymentEventPublisher publisher, BankGateway bank,
                                  PaymentMetrics metrics, Clock clock, IdGenerator ids, RecoveryProperties recovery, com.paygate.application.port.out.PaymentCommit commit) {
        return new PaymentService(repository, publisher, bank, metrics, clock, ids,
                new RecoveryPolicy(recovery.staleAfter(), recovery.batchSize()), commit);
    }
}
