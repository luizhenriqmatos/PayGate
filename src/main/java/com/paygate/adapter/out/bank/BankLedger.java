package com.paygate.adapter.out.bank;

import com.paygate.domain.model.BankDecision;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Optional;

/** Independent commit simulates an acquirer that survives a local transaction rollback. */
@Component
public class BankLedger {
    private final JdbcTemplate db;
    private final TransactionTemplate independent;

    public BankLedger(JdbcTemplate db, PlatformTransactionManager manager) {
        this.db = db;
        independent = new TransactionTemplate(manager);
        independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public BankDecision reconcile(String id, String operation, String data, BankDecision proposed) {
        return independent.execute(status -> {
            Optional<BankDecision> known = lookup(id, operation, data);
            if (known.isPresent()) return known.get();
            db.update("""
                insert into simulated_bank(payment_id,operation,request_data,reference,reason)
                values (?,?,?,?,?) on conflict (payment_id,operation) do nothing
                """, id, operation, data, proposed.reference(), proposed.reason());
            return lookup(id, operation, data).orElseThrow();
        });
    }

    private Optional<BankDecision> lookup(String id, String operation, String data) {
        return db.query("select * from simulated_bank where payment_id=? and operation=?", (rs, n) -> {
            if (!data.equals(rs.getString("request_data"))) {
                throw new IllegalStateException("Inconsistent bank operation " + id);
            }
            String ref = rs.getString("reference");
            return ref == null ? BankDecision.declined(rs.getString("reason")) : BankDecision.approved(ref);
        }, id, operation).stream().findFirst();
    }
}
