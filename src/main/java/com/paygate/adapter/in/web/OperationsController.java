package com.paygate.adapter.in.web;

import com.paygate.adapter.out.bank.SimulatedBankClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/simulation")
@ConditionalOnProperty(prefix="paygate.simulation", name="enabled", havingValue="true")
class OperationsController {
    private final JdbcTemplate db;
    private final SimulatedBankClient client;

    OperationsController(JdbcTemplate db, SimulatedBankClient client) {
        this.db = db;
        this.client = client;
    }

    @PostMapping(value="/lost-reply", consumes="application/json")
    void loseReply() {
        client.loseNextApproval();
    }

    @GetMapping("/operations")
    Map<String,Object> operations() {
        return Map.of("totals", db.queryForMap("""
            select count(*) as total, count(*) filter(where status='SETTLED') as settled,
            count(*) filter(where status='REJECTED') as rejected,
            (select count(*) from payment_outbox where sent_at is null) as pending from payments
            """), "payments", db.queryForList("""
            select id, amount, currency, status, trace_id, failure_reason,
            (select count(*) from simulated_bank b where b.payment_id=p.id and b.operation='AUTHORIZE'
              and reference is not null) as approvals
            from payments p order by created_at desc limit 40
            """), "events", db.queryForList("""
            select payment_id,kind,attempts,sent_at is not null as sent,broker_offset,event_id
            from payment_outbox order by created_at desc limit 40
            """));
    }
}
