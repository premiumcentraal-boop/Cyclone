"""Host SQLite crash/restart check plus production ordering guards; not a device/relay test."""
from pathlib import Path
import re
import sqlite3
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / "apps/mobile/app/src/main/java/com/cyclone/mobile"
TRACE = (BASE / "ai/AgentTraceStore.kt").read_text()
QUEUE = (BASE / "gateway/TelepathicSenderQueue.java").read_text()
LINKS = (BASE / "gateway/TelepathicDistanceLinks.kt").read_text()
WAN = (BASE / "gateway/TelepathicWan.kt").read_text()


def joined_sql(source, start, end):
    return "".join(re.findall(r'"([^"\n]*)"', source[source.index(start):source.index(end, source.index(start))]))


class TelepathicCompletionGuards(unittest.TestCase):
    def test_terminal_insert_and_delivery_rollback_or_commit_together(self):
        # Use the exact production table and terminal update predicate. Python's SQLite
        # reconstructs the transaction inputs; this does not stand in for Android wiring.
        table = joined_sql(
            TRACE, '"CREATE TABLE completion_delivery', '\n    }')
        predicates = re.findall(r'"(id=\? AND ended_at IS NULL)"', TRACE)
        self.assertGreaterEqual(len(predicates), 2)
        where = predicates[-1]
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "trace.db"
            with sqlite3.connect(path) as db:
                db.execute("CREATE TABLE sessions (id TEXT PRIMARY KEY, status TEXT, ended_at INTEGER)")
                db.execute(table)
                db.execute("INSERT INTO sessions VALUES ('run-a', 'RUNNING', NULL)")
            db.close()
            db = sqlite3.connect(path)
            db.execute(f"UPDATE sessions SET status='PAUSED' WHERE {where}", ("run-a",))
            db.commit()
            self.assertEqual(db.execute("SELECT ended_at FROM sessions").fetchone(), (None,))
            self.assertEqual(db.execute("SELECT count(*) FROM completion_delivery").fetchone(), (0,))
            # Simulate interruption between terminal status and transfer-intent insert.
            db.execute(f"UPDATE sessions SET status='COMPLETED', ended_at=900 WHERE {where}", ("run-a",))
            db.close()
            with sqlite3.connect(path) as db:
                self.assertEqual(db.execute("SELECT status FROM sessions").fetchone(), ("PAUSED",))
                self.assertEqual(db.execute("SELECT count(*) FROM completion_delivery").fetchone(), (0,))
                # Resume and atomically persist one proof under the original ID.
                db.execute(f"UPDATE sessions SET status='RUNNING' WHERE {where}", ("run-a",))
                self.assertEqual(db.execute(f"UPDATE sessions SET status='COMPLETED', ended_at=900 WHERE {where}", ("run-a",)).rowcount, 1)
                db.execute("INSERT INTO completion_delivery VALUES ('run-a','pair-a',1,10,2,900,900)")
            db.close()
            with sqlite3.connect(path) as db:
                self.assertEqual(db.execute(f"UPDATE sessions SET status='STOPPED' WHERE {where}", ("run-a",)).rowcount, 0)
                self.assertEqual(db.execute("SELECT trace_id,state FROM completion_delivery").fetchall(), [("run-a", 2)])
                with self.assertRaises(sqlite3.IntegrityError):
                    db.execute("INSERT INTO completion_delivery VALUES ('run-a','pair-a',1,10,4,900,901)")
            db.close()

    def test_consent_scope_and_dedup_at_the_two_queue_boundaries(self):
        self.assertIn("it.consentSince <= started", TRACE)
        # Existing USB v5 contract already understands suspended; never serialize a pause as a failure.
        self.assertIn('"PAUSED", "SUSPENDED" -> "suspended"', (BASE / "ai/RunInsight.kt").read_text())
        self.assertEqual(WAN.count("it.since == dest.consentSince"), 2)
        self.assertIn("if (resolved) store.removeCompletionIntent(intent)", WAN)
        self.assertIn("exactTerminalRetry && revision==c.getLong(0) && state==c.getInt(1) && elapsed==c.getLong(2)", QUEUE)
        self.assertLess(QUEUE.index("exactTerminalRetry &&"), QUEUE.index("wire.seal("))
        self.assertIn("enqueueTerminalOnce", LINKS)

    def test_ack_then_timestamp_and_remote_revoke_is_authentication_gated(self):
        ack = QUEUE[QUEUE.index("public boolean acknowledge"):QUEUE.index("public void revokeLocally")]
        self.assertLess(ack.index("wire.acknowledges"), ack.index('INSERT INTO last_receipt'))
        self.assertLess(ack.index('INSERT INTO last_receipt'), ack.index("db.setTransactionSuccessful()"))
        check = LINKS[LINKS.index("private fun checkPeer"):LINKS.index("fun hasPending")]
        self.assertLess(check.index("MessageDigest.isEqual(notice, proof)"), check.index("peerRevoked = true"))
        self.assertNotIn(".gone()", LINKS)
        probe = LINKS[LINKS.index("fun checkConnection"):LINKS.index("private fun checkPeer")]
        self.assertNotIn(".put(", probe)
        self.assertNotIn("acknowledge(", probe)
        self.assertIn("it != authenticatedRevoked(app)?.sid", LINKS)
