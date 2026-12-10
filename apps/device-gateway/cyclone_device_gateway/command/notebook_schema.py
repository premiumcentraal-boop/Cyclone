"""Additive local page-agent state, in the same DB as the actual pages and rows.
No bearer, model label, external conversation, provider key or raw transcript in these records.
"""
NOTEBOOK_SCHEMA = (
    "CREATE TABLE nb_actor (id TEXT PRIMARY KEY, label TEXT NOT NULL, created INTEGER NOT NULL)",
    "CREATE TABLE nb_page (pid TEXT PRIMARY KEY, tid TEXT NOT NULL UNIQUE, props TEXT NOT NULL, rev INTEGER NOT NULL)",
    "CREATE TABLE nb_visit (id TEXT PRIMARY KEY, cid TEXT NOT NULL UNIQUE, pid TEXT NOT NULL, aid TEXT NOT NULL, started INTEGER NOT NULL)",
    "CREATE INDEX nb_visit_page ON nb_visit(pid,started)",
    "CREATE TABLE nb_change (n INTEGER PRIMARY KEY AUTOINCREMENT, pid TEXT NOT NULL, vid TEXT NOT NULL, aid TEXT NOT NULL, "
    "label TEXT NOT NULL, verb TEXT NOT NULL, target TEXT NOT NULL, at INTEGER NOT NULL, seq INTEGER NOT NULL, "
    "call_key TEXT NOT NULL, digest TEXT NOT NULL, result TEXT NOT NULL, UNIQUE(pid,aid,call_key))",
    "CREATE INDEX nb_change_page ON nb_change(pid,n)",
    "CREATE TRIGGER nb_change_keep BEFORE UPDATE ON nb_change BEGIN SELECT RAISE(ABORT,'immutable notebook receipt'); END",
    "CREATE TRIGGER nb_change_retain BEFORE DELETE ON nb_change BEGIN SELECT RAISE(ABORT,'immutable notebook receipt'); END",
)
