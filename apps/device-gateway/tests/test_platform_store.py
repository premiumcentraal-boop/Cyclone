"""Plan 76, stage 0: the store layer and the numbered migrations of the Command Center file."""
from __future__ import annotations

import shutil
import sqlite3
import sys
import threading
from contextlib import closing
from pathlib import Path

import pytest

from cyclone_device_gateway.command.center import CommandCenter
from cyclone_device_gateway.command.store import MIGRATIONS, Database, Migration, MigrationError, Migrator
from cyclone_device_gateway.command.store.migrations import KEEP_BACKUPS, TABLE, check_list
from test_command_center import FakeContract

sys.path.insert(0, str(Path(__file__).resolve().parents[3] / "scripts" / "platform"))
import seed  # noqa: E402


def connect(path: Path) -> sqlite3.Connection:
    db = sqlite3.connect(str(path), check_same_thread=False, isolation_level=None)
    db.row_factory = sqlite3.Row
    return db


@pytest.fixture()
def store(tmp_path: Path) -> Database:
    return Database(connect(tmp_path / "s.db"), threading.RLock())


# ---------------------------------------------------------------- Database

def test_reads_and_writes(store: Database) -> None:
    store.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT)")
    assert store.execute_many("INSERT INTO t(v) VALUES (?)", [("a",), ("b",)]) == 2
    assert [r["v"] for r in store.query("SELECT v FROM t ORDER BY id")] == ["a", "b"]
    assert store.one("SELECT v FROM t WHERE v = ?", ("b",))["v"] == "b"
    assert store.scalar("SELECT COUNT(*) FROM t") == 2
    assert store.one("SELECT v FROM t WHERE v = 'z'") is None
    assert store.columns("t") == {"id", "v"} and store.columns("missing") == set()
    with pytest.raises(ValueError):
        store.columns("t; DROP TABLE t")


def test_a_transaction_is_all_or_nothing(store: Database) -> None:
    store.execute("CREATE TABLE t (v TEXT)")
    with store.transaction():
        store.execute("INSERT INTO t VALUES ('kept')")
    with pytest.raises(RuntimeError):
        with store.transaction():
            store.execute("INSERT INTO t VALUES ('lost')")
            raise RuntimeError("boom")
    assert [r["v"] for r in store.query("SELECT v FROM t")] == ["kept"]


def test_a_nested_failure_rolls_back_only_its_own_work(store: Database) -> None:
    store.execute("CREATE TABLE t (v TEXT)")
    with store.transaction():
        store.execute("INSERT INTO t VALUES ('outer')")
        with pytest.raises(ValueError):
            with store.transaction():
                store.execute("INSERT INTO t VALUES ('inner')")
                raise ValueError("inner fails")
        store.execute("INSERT INTO t VALUES ('after')")
    assert sorted(r["v"] for r in store.query("SELECT v FROM t")) == ["after", "outer"]


def test_the_store_needs_an_autocommit_connection(tmp_path: Path) -> None:
    with pytest.raises(ValueError):
        Database(sqlite3.connect(str(tmp_path / "x.db")), threading.RLock())  # default isolation level: not autocommit


def test_inside_an_outer_transaction_the_store_joins_it(tmp_path: Path) -> None:
    """An older module may open its own transaction (the vault's restore does) and reach the store inside it. The store's
    work then commits or rolls back with that transaction, and its own failure undoes only its own work."""
    db = connect(tmp_path / "y.db")
    store = Database(db, threading.RLock())
    store.execute("CREATE TABLE t (v TEXT)")
    db.execute("BEGIN")
    with store.transaction():
        store.execute("INSERT INTO t VALUES ('joined')")
    assert db.in_transaction, "the store did not commit the outer transaction"
    with pytest.raises(ValueError):
        with store.transaction():
            store.execute("INSERT INTO t VALUES ('undone')")
            raise ValueError("inner fails")
    db.execute("ROLLBACK")
    assert store.query("SELECT v FROM t") == [], "the outer rollback takes the store's work with it"
    db.execute("BEGIN")
    with store.transaction():
        store.execute("INSERT INTO t VALUES ('kept')")
    db.execute("COMMIT")
    assert [r["v"] for r in store.query("SELECT v FROM t")] == ["kept"]


# ---------------------------------------------------------------- the migration list

def test_the_shipped_list_is_valid_and_starts_with_adoption() -> None:
    check_list(MIGRATIONS)
    assert MIGRATIONS[0].id == 1 and MIGRATIONS[0].statements == ()


@pytest.mark.parametrize("bad", [
    (Migration(2, "skips one"),),
    (Migration(1, "a"), Migration(2, "a")),
    (Migration(1, " "),),
    (Migration(1, "owns a transaction", ("BEGIN",)),),
    (Migration(1, "sets the version", ("PRAGMA user_version = 9",)),),
    (Migration(1, "edits the history", (f"DELETE FROM {TABLE}",)),),
    (Migration(1, "empty statement", ("  ",)),),
])
def test_a_bad_list_is_refused(bad: tuple[Migration, ...]) -> None:
    with pytest.raises(ValueError):
        check_list(bad)


def test_a_trigger_with_begin_inside_is_allowed() -> None:
    check_list((Migration(1, "trigger", ("CREATE TRIGGER x AFTER INSERT ON t BEGIN SELECT 1; END",)),))


# ---------------------------------------------------------------- Migrator

TWO = (Migration(1, "adopt"), Migration(2, "add a table", ("CREATE TABLE extra (id INTEGER PRIMARY KEY)",)))


def test_a_fresh_file_reaches_the_latest_version_once(store: Database) -> None:
    first = Migrator(store, TWO, clock=lambda: 5).apply()
    assert first["version"] == 2 and first["ran"] == [1, 2] and first["pending"] == []
    assert [a["id"] for a in first["applied"]] == [1, 2] and first["applied"][0]["appliedAt"] == 5
    again = Migrator(store, TWO).apply()
    assert again["ran"] == [] and again["version"] == 2
    assert store.columns("extra") == {"id"}


def test_a_newer_file_is_refused_and_left_untouched(store: Database) -> None:
    Migrator(store, TWO).apply()
    before = [tuple(r) for r in store.query(f"SELECT * FROM {TABLE}")]
    with pytest.raises(MigrationError, match="newer Cyclone"):
        Migrator(store, TWO[:1]).apply()
    assert [tuple(r) for r in store.query(f"SELECT * FROM {TABLE}")] == before and store.user_version() == 2


def test_a_version_ahead_of_the_build_is_refused(store: Database) -> None:
    store.execute("PRAGMA user_version = 7")
    with pytest.raises(MigrationError, match="newer Cyclone"):
        Migrator(store, TWO).apply()


def test_an_applied_migration_that_changed_is_refused(store: Database) -> None:
    Migrator(store, TWO).apply()
    edited = (TWO[0], Migration(2, "add a table", ("CREATE TABLE extra (id INTEGER PRIMARY KEY, more TEXT)",)))
    with pytest.raises(MigrationError, match="changed after it was applied"):
        Migrator(store, edited).apply()


def test_a_history_that_disagrees_with_the_version_is_refused(store: Database) -> None:
    Migrator(store, TWO).apply()
    store.execute("PRAGMA user_version = 1")
    with pytest.raises(MigrationError, match="does not match"):
        Migrator(store, TWO).apply()


def test_a_history_with_a_gap_is_refused(store: Database) -> None:
    three = TWO + (Migration(3, "third"),)
    Migrator(store, three).apply()
    store.execute(f"DELETE FROM {TABLE} WHERE id = 2")
    with pytest.raises(MigrationError, match="gap"):
        Migrator(store, three).apply()


def test_a_failing_migration_changes_nothing(store: Database) -> None:
    Migrator(store, TWO[:1]).apply()
    broken = TWO[:1] + (Migration(2, "half done", ("CREATE TABLE half (id INTEGER)", "CREATE TABLE half (id INTEGER)")),)
    with pytest.raises(sqlite3.OperationalError):
        Migrator(store, broken).apply()
    assert store.user_version() == 1 and store.columns("half") == set()
    assert [r["id"] for r in store.query(f"SELECT id FROM {TABLE}")] == [1]


def test_a_backup_is_made_before_a_change_and_only_five_are_kept(tmp_path: Path) -> None:
    db = connect(tmp_path / "cc.db")
    store = Database(db, threading.RLock())
    store.execute("CREATE TABLE keep (v TEXT)")
    store.execute("INSERT INTO keep VALUES ('owner data')")
    backups = tmp_path / "backups"
    Migrator(store, TWO[:1], backups=backups, connection=db).apply()
    assert not backups.exists(), "adoption changes nothing, so it needs no copy"
    migrations = list(TWO[:1])
    for n in range(2, 2 + KEEP_BACKUPS + 2):
        migrations.append(Migration(n, f"table {n}", (f"CREATE TABLE t{n} (id INTEGER)",)))
        Migrator(store, migrations, clock=lambda n=n: n, backups=backups, connection=db).apply()
    copies = sorted(backups.glob("command-schema-*.db"))
    assert len(copies) == KEEP_BACKUPS
    newest = max(copies, key=lambda p: p.stat().st_mtime)
    copy = connect(newest)
    assert copy.execute("SELECT v FROM keep").fetchone()[0] == "owner data"
    copy.close()


# ---------------------------------------------------------------- the Command Center file

def wind_back_to_alpha_155(db: sqlite3.Connection) -> None:
    """Make a file look as alpha 155 left it: no migration history, no ledger, no outbox and none of its triggers."""
    for (name,) in db.execute("SELECT name FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'cc_out_%'").fetchall():
        db.execute(f"DROP TRIGGER {name}")
    for table in ("cc_event", "cc_projection", "cc_outbox", TABLE):
        db.execute(f"DROP TABLE IF EXISTS {table}")
    db.execute("PRAGMA user_version = 0")


def center_at(path: Path, phones: list[dict]) -> CommandCenter:
    return CommandCenter(path, FakeContract(), lambda: phones)


def center_before_notebook(path: Path, phones, monkeypatch, through: int) -> CommandCenter:
    """Only build the recorded historical migrations. Never erase today's Notebook data to fake old input."""
    from cyclone_device_gateway.command import store as store_module
    assert through in (3, 5)
    with monkeypatch.context() as legacy:
        legacy.setattr(store_module, "MIGRATIONS", MIGRATIONS[:through])
        center = center_at(path, phones)
    assert center.store.user_version() == through
    assert not center.store.query("SELECT name FROM sqlite_master WHERE name GLOB 'nb_*'")
    return center


def logical_rows(db, tables):
    # Constant table names supplied by these fixtures; keep exact values, IDs and ordering, not only counts.
    return {table: [tuple(r) for r in db.execute(f"SELECT * FROM {table} ORDER BY rowid")] for table in tables}


def test_a_new_command_center_records_its_schema(tmp_path: Path) -> None:
    phones = seed.devices(2)
    center = center_at(tmp_path / "cc.db", phones)
    try:
        assert center.schema["version"] == len(MIGRATIONS) and center.store.user_version() == len(MIGRATIONS)
    finally:
        center.stop()


def test_an_alpha_155_file_upgrades_with_every_record_kept(tmp_path: Path, monkeypatch) -> None:
    """Seed with the historical ledger/workspace migration set, then remove that test-only ledger/history.
    A supposed alpha-155 file with schema-6 Notebook objects is not valid legacy input."""
    phones = seed.devices(seed.SMALL.phones)
    original = tmp_path / "old" / "command.db"
    center = center_before_notebook(original, phones, monkeypatch, through=3)
    made = seed.seed(center, seed.SMALL, phones)
    preserved = logical_rows(center._db, ("account", "task", "cc_table", "cc_property", "cc_row", "cc_view", "audit"))
    counts = {"accounts": len(center.list_accounts()), "tasks": len(center.list_tasks(limit=1000)),
              "rows": len(center.tables.all_rows(made["tableId"])), "pages": len(center.pages.tree())}
    wind_back_to_alpha_155(center._db)
    center.stop()
    copy = tmp_path / "new" / "command.db"
    copy.parent.mkdir()
    shutil.copy2(original, copy)
    upgraded = center_at(copy, phones)
    try:
        assert upgraded.schema["version"] == len(MIGRATIONS) and upgraded.schema["ran"] == [m.id for m in MIGRATIONS]
        assert {"accounts": len(upgraded.list_accounts()), "tasks": len(upgraded.list_tasks(limit=1000)),
                "rows": len(upgraded.tables.all_rows(made["tableId"])), "pages": len(upgraded.pages.tree())} == counts
        assert logical_rows(upgraded._db, preserved) == preserved
        assert upgraded.verify_audit()
        # Migration 2's backfill: every row of the old file is in the ledger, and the projections match the tables.
        assert upgraded.ledger.reconcile()["ok"], upgraded.ledger.reconcile()
        assert len(upgraded.ledger.projections("account")) == counts["accounts"]
        assert upgraded.ledger.verify()["intact"]
    finally:
        upgraded.stop()


def test_schema5_backup_and_populated_notebook_reopen_without_loss(tmp_path: Path, monkeypatch) -> None:
    path = tmp_path / "live" / "command.db"
    phones = seed.devices(seed.SMALL.phones)
    old = center_before_notebook(path, phones, monkeypatch, through=5)
    try:
        seed.seed(old, seed.SMALL, phones)
        page = old.pages.create({"title": "Original field notes", "blocks": [{"type": "p", "text": [{"t": "Keep me."}]}]})
        owner = logical_rows(old._db, ("account", "task", "page", "cc_table", "cc_property", "cc_row", "cc_view", "audit"))
        history = logical_rows(old._db, (TABLE,))[TABLE]
    finally:
        old.stop()

    upgraded = center_at(path, phones)
    try:
        assert upgraded.schema["ran"] == [6] and logical_rows(upgraded._db, owner) == owner
        assert logical_rows(upgraded._db, (TABLE,))[TABLE][:5] == history
        upgraded.notebook.enable(page["id"], {})
        visit = upgraded.notebook.visit(page["id"], {})
        saved = logical_rows(upgraded._db, ("nb_page", "nb_actor", "nb_visit", "nb_change"))
        assert saved["nb_page"] and saved["nb_actor"] and saved["nb_visit"]
    finally:
        upgraded.stop()
    reopened = center_at(path, phones)
    try:
        assert not reopened.schema["ran"] and logical_rows(reopened._db, saved) == saved
        assert reopened.notebook.attached(visit["conversationId"]) and reopened.verify_audit()
    finally:
        reopened.stop()

    # Real SQLite backup from before migration 6. Restore a COPY, never open the original for writing.
    backups = list((path.parent / "backups").glob("command-schema-5-*.db"))
    assert len(backups) == 1
    backup = backups[0]
    before = backup.read_bytes()
    with closing(sqlite3.connect(backup.resolve().as_uri() + "?mode=ro", uri=True)) as db:
        assert db.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
        assert db.execute("PRAGMA user_version").fetchone()[0] == 5
        assert not db.execute("SELECT name FROM sqlite_master WHERE name GLOB 'nb_*'").fetchall()
        assert logical_rows(db, owner) == owner and logical_rows(db, (TABLE,))[TABLE] == history
    restore = tmp_path / "restored" / "command.db"
    restore.parent.mkdir()
    shutil.copyfile(backup, restore)
    restored = center_at(restore, phones)
    try:
        assert restored.schema["ran"] == [6] and logical_rows(restored._db, owner) == owner
        assert restored.verify_audit() and restored._db.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
    finally:
        restored.stop()
    assert backup.read_bytes() == before


def test_schema5_collision_is_not_adopted_or_erased(tmp_path: Path, monkeypatch) -> None:
    old = center_before_notebook(tmp_path / "conflict.db", [], monkeypatch, through=5)
    try:
        # A foreign table at the *third* CREATE must roll back two earlier CREATEs and preserve its row.
        old.store.execute("CREATE TABLE nb_visit (legacy_note TEXT)")
        old.store.execute("INSERT INTO nb_visit VALUES ('Keep this original record')")
        before = logical_rows(old._db, (TABLE, "nb_visit"))
        with pytest.raises(sqlite3.OperationalError, match="nb_visit already exists"):
            Migrator(old.store, MIGRATIONS, backups=tmp_path / "backups", connection=old._db).apply()
        assert old.store.user_version() == 5 and logical_rows(old._db, before) == before
        assert not old.store.columns("nb_actor") and not old.store.columns("nb_page")
        assert old.store.scalar("PRAGMA integrity_check") == "ok"
    finally:
        old.stop()


def test_a_file_from_a_newer_cyclone_is_refused_at_start(tmp_path: Path) -> None:
    path = tmp_path / "cc.db"
    center_at(path, []).stop()
    db = sqlite3.connect(str(path), isolation_level=None)
    db.execute(f"INSERT INTO {TABLE}(id, name, checksum, applied_at) VALUES (?,?,?,?)", (len(MIGRATIONS) + 1, "future", "x", 1))
    db.execute(f"PRAGMA user_version = {len(MIGRATIONS) + 1}")
    db.close()
    with pytest.raises(MigrationError, match="newer Cyclone"):
        center_at(path, [])
