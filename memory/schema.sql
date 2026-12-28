PRAGMA foreign_keys=ON;
PRAGMA synchronous=FULL;
CREATE TABLE IF NOT EXISTS archives (
    source TEXT NOT NULL, revision INTEGER NOT NULL, kind TEXT NOT NULL,
    body TEXT NOT NULL, sha256 TEXT NOT NULL, received_at TEXT DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY(source,revision)
);
CREATE TABLE IF NOT EXISTS sources (
    source TEXT PRIMARY KEY, revision INTEGER NOT NULL, active INTEGER NOT NULL DEFAULT 1,
    FOREIGN KEY(source,revision) REFERENCES archives(source,revision)
);
CREATE TABLE IF NOT EXISTS requests (
    id TEXT PRIMARY KEY, digest TEXT NOT NULL, result TEXT NOT NULL,
    created_at TEXT DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS records (
    id TEXT PRIMARY KEY, source TEXT, origin_key TEXT, source_revision INTEGER,
    kind TEXT NOT NULL, day TEXT, section TEXT NOT NULL, title TEXT NOT NULL,
    body TEXT NOT NULL, extra TEXT NOT NULL,
    version INTEGER NOT NULL CHECK(version>0), state TEXT NOT NULL
        CHECK(state IN ('current','retracted','superseded','reference')),
    updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(source,origin_key),
    FOREIGN KEY(source,source_revision) REFERENCES archives(source,revision)
);
CREATE INDEX IF NOT EXISTS by_date ON records(kind,state,day);
CREATE INDEX IF NOT EXISTS by_subject ON records(section,title,state);
CREATE TABLE IF NOT EXISTS revisions (
    seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT NOT NULL REFERENCES records(id),
    version INTEGER NOT NULL, operation TEXT NOT NULL, snapshot TEXT NOT NULL,
    created_at TEXT DEFAULT CURRENT_TIMESTAMP, UNIQUE(id,version)
);
CREATE TABLE IF NOT EXISTS measurements (
    id TEXT NOT NULL REFERENCES records(id), metric TEXT NOT NULL,
    value_text TEXT NOT NULL, unit TEXT NOT NULL, qualifier TEXT NOT NULL DEFAULT '',
    PRIMARY KEY(id,metric)
);
CREATE INDEX IF NOT EXISTS by_metric ON measurements(metric,id);
CREATE TABLE IF NOT EXISTS migrations (
    manifest TEXT PRIMARY KEY, sources INTEGER NOT NULL, entries INTEGER NOT NULL,
    committed_at TEXT DEFAULT CURRENT_TIMESTAMP
);
PRAGMA user_version=1;
