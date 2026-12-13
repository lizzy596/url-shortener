-- Additive migration: existing rows retain their destinations and click totals.
-- Epoch seconds plus nanoseconds preserve Instant precision without epoch-nanos overflow.
ALTER TABLE urls ADD COLUMN expires_at_epoch_second INTEGER;
ALTER TABLE urls ADD COLUMN expires_at_nano INTEGER CHECK (expires_at_nano IS NULL OR (expires_at_nano >= 0 AND expires_at_nano < 1000000000));
ALTER TABLE urls ADD COLUMN password_hash TEXT;
