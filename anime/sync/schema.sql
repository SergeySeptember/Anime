CREATE TABLE IF NOT EXISTS library_records (
    key TEXT PRIMARY KEY NOT NULL,
    body TEXT NOT NULL,
    changed_at INTEGER NOT NULL,
    writer TEXT NOT NULL,
    revision INTEGER NOT NULL UNIQUE
);
