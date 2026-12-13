CREATE TABLE IF NOT EXISTS urls (
    short_code TEXT PRIMARY KEY NOT NULL CHECK (length(short_code) = 8),
    destination_url TEXT NOT NULL,
    total_clicks INTEGER NOT NULL DEFAULT 0 CHECK (total_clicks >= 0),
    expires_at_epoch_second INTEGER,
    expires_at_nano INTEGER CHECK (expires_at_nano IS NULL OR (expires_at_nano >= 0 AND expires_at_nano < 1000000000)),
    password_hash TEXT,
    CHECK ((expires_at_epoch_second IS NULL) = (expires_at_nano IS NULL))
);
