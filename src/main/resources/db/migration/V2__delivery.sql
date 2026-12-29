CREATE TABLE payment_outbox (
  event_id varchar(64) PRIMARY KEY,
  payment_id varchar(64) NOT NULL REFERENCES payments(id),
  kind text NOT NULL, payload text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  available_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  attempts integer NOT NULL DEFAULT 0,
  sent_at timestamptz, broker_offset bigint
);
CREATE INDEX outbox_due ON payment_outbox(available_at) WHERE sent_at IS NULL;
CREATE INDEX outbox_history ON payment_outbox(payment_id,created_at DESC);
CREATE INDEX payments_recent ON payments(created_at DESC);
CREATE TABLE simulated_bank (
  payment_id varchar(64) NOT NULL, operation text NOT NULL, request_data text NOT NULL,
  reference text, reason text, PRIMARY KEY(payment_id,operation),
  CHECK ((reference IS NULL) <> (reason IS NULL))
);
