"""Run with py -3 tools/test_history_pages.py. Uses local synthetic data only."""
import json
import re
import sqlite3
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / "app"
SRC = ROOT / "src/main/java/com/sambasync/tool/data/local"


def query(dao, method, previous=None):
    source = (SRC / "dao" / f"{dao}.kt").read_text("utf-8")
    entries = {}
    for match in re.finditer(r'@Query\(\s*("""[\s\S]*?"""|"[^"\n]*")\s*\)\s*(?:suspend\s+)?fun\s+(\w+)', source):
        sql, name = match.groups()
        sql = sql[3:-3] if sql.startswith('"""') else sql[1:-1]
        for key, value in re.findall(r'const val (\w+) = "([^"\n]+)"', source):
            sql = sql.replace("$" + key, value)
        entries[name] = sql
    return entries[method if method in entries else previous]


class HistoryQueries(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.db = sqlite3.connect(":memory:")
        cls.db.row_factory = sqlite3.Row
        schema = json.loads(next((ROOT / "schemas").rglob("8.json")).read_text("utf-8"))["database"]
        for entity in schema["entities"]:
            for ddl in [entity["createSql"]] + [i["createSql"] for i in entity["indices"]]:
                cls.db.execute(ddl.replace("${TABLE_NAME}", entity["tableName"]))
        for n in range(1205):
            path = f"file-{n:04d}"
            cls.insert("run_files", runId="run", relativePath=path, state="REVIEW" if n in (1011, 1130) else "DONE",
                       payload="x" * 4096)
            cls.insert("sync_file_details", detailId=path, syncLogId="old", relativePath=path, startTime=n // 7)
            cls.insert("sync_logs", logId=path, startTime=n // 7,
                       status=("WAITING", "FAILED", "PARTIAL_SUCCESS")[n % 3] if n % 19 == 0 else "SUCCESS")
        cls.insert("run_files", runId="other", relativePath="file-0000", state="REVIEW")
        cls.insert("sync_file_details", detailId="other", syncLogId="other")
        cls.insert("sync_tasks", taskId="live")
        cls.insert("sync_tasks", taskId="no-history")
        # Same start time, different insertion order and log ID order. Older releases enumerated ties in rowid order.
        cls.db.execute("UPDATE sync_logs SET taskId='live' WHERE logId IN ('file-0001','file-0007','file-0008','file-0009')")
        cls.v8_home = {}
        owners = {row[0] for row in cls.db.execute("SELECT taskId FROM sync_tasks")}
        for row in cls.db.execute(query("SyncLogDao", "getAllLogs")):
            if row["taskId"] in owners:
                cls.v8_home.setdefault(row["taskId"], row["logId"])
        app = (SRC / "AppDatabase.kt").read_text("utf-8")
        migration = re.search(r'MIGRATION_8_9 = object.*?override fun migrate.*?\{(.*?)\n            \}', app, re.S)
        if migration:
            for sql in re.findall(r'db.execSQL\("((?:CREATE|DROP) INDEX [^"]+)"\)', migration[1]):
                cls.db.execute(sql)
        cls.db.commit()

    @classmethod
    def insert(cls, table, **values):
        required = {c[1]: 0 if c[2] == "INTEGER" else "" for c in cls.db.execute(f'PRAGMA table_info({table})') if c[3]}
        required.update(values)
        cls.db.execute(f'INSERT INTO {table} ({",".join(required)}) VALUES ({",".join("?" * len(required))})', tuple(required.values()))

    @classmethod
    def tearDownClass(cls):
        cls.db.close()

    def test_modern_page_does_not_read_plan_json(self):
        sql = query("RunDao", "observeListPage", "observePage")
        for start in (0, 80, 1200):
            rows = self.db.execute(sql, dict(id="run", limit=40, offset=start)).fetchall()
            self.assertEqual([f"file-{n:04d}" for n in range(start, min(start + 40, 1205))], [r["relativePath"] for r in rows])
            self.assertNotIn("payload", rows[0].keys(), "File list reads JSON meant for the individual dialog")

    def test_legacy_reads_only_requested_page_in_stable_order(self):
        sql = query("SyncFileDetailDao", "observeDetailPage", "getDetailsBySyncLogId")
        args = dict(syncLogId="old", limit=40, offset=40)
        rows = self.db.execute(sql, args).fetchall()
        self.assertEqual([f"file-{n:04d}" for n in range(40, 80)], [r["relativePath"] for r in rows])
        self.assert_indexed_order(sql, args)
        self.assertEqual(1205, self.db.execute(query("SyncFileDetailDao", "observeDetailCount"), args).fetchone()[0])

    def test_review_shortcut_reads_one_file_and_its_exact_position(self):
        sql = query("RunDao", "firstReviewWithPosition")
        args = dict(id="run")
        match, = self.db.execute(sql, args)
        self.assertEqual(("file-1011", 1011), (match["relativePath"], match["position"]))
        self.assert_indexed_order(sql, args)
        self.assertIsNone(self.db.execute(sql, dict(id="missing")).fetchone())

    def test_activity_pages_and_attention_counts(self):
        counts = self.db.execute(query("SyncLogDao", "observeHistoryCounts")).fetchone()
        self.assertEqual((1205, 64), tuple(counts))
        for method, expected in [
            ("observeHistoryPage", list(range(1204, -1, -1))),
            ("observeAttentionPage", list(range(1197, -1, -19))),
        ]:
            sql = query("SyncLogDao", method, "getAllLogs")
            for start in (0, 40):
                args = dict(limit=40, offset=start)
                rows = self.db.execute(sql, args).fetchall()
                self.assertEqual([f"file-{n:04d}" for n in expected[start:start + 40]], [r["logId"] for r in rows])
                self.assertNotIn("conflictDetails", rows[0].keys())
                self.assert_indexed_order(sql, args)

    def test_home_reads_one_latest_log_per_existing_task(self):
        sql = query("SyncLogDao", "observeLatestTaskLogs", "getAllLogs")
        rows = self.db.execute(sql).fetchall()
        self.assertEqual({"live": "file-0007"}, self.v8_home)
        self.assertEqual(self.v8_home, {r["taskId"]: r["logId"] for r in rows})
        self.assertEqual([("live", "file-0007")], [(r["taskId"], r["logId"]) for r in rows])
        self.assert_indexed_order(sql, {})

    def assert_indexed_order(self, sql, args):
        plan = [r[3] for r in self.db.execute("EXPLAIN QUERY PLAN " + sql, args)]
        self.assertFalse(any("TEMP B-TREE" in step for step in plan), plan)


def compare():
    """Compare the old full-row queries with the current list queries on the same fixture."""
    HistoryQueries.setUpClass()
    db = HistoryQueries.db
    args = dict(id="run", syncLogId="old", limit=40, offset=0)
    def read(dao, method, params=args):
        return db.execute(query(dao, method), params).fetchall()
    try:
        full = read("RunDao", "observePage")
        page = read("RunDao", "observeListPage")
        old_shortcut = []
        for start in range(0, 1205, 500):
            old_shortcut.extend(read("RunDao", "observePage", dict(id="run", limit=500, offset=start)))
            if any(r["state"] == "REVIEW" for r in old_shortcut):
                break
        print("Local fixture: 1,205 logs, 1,205 files, 4,096 bytes of plan JSON per file.")
        print("Comparison                                    before   after")
        metrics = [
            ("activity history rows returned on open", len(read("SyncLogDao", "getAllLogs")), len(read("SyncLogDao", "observeHistoryPage"))),
            ("task home rows returned (one current log)", len(read("SyncLogDao", "getAllLogs")), len(read("SyncLogDao", "observeLatestTaskLogs"))),
            ("old file rows returned on first page", len(read("SyncFileDetailDao", "getDetailsBySyncLogId")), len(read("SyncFileDetailDao", "observeDetailPage"))),
            ("modern list JSON bytes on first page", sum(len(r["payload"]) for r in full), sum(len(r["payload"]) for r in page if "payload" in r.keys())),
            ("full records to locate review at item 1,012", len(old_shortcut), len(read("RunDao", "firstReviewWithPosition"))),
        ]
        for title, before, after in metrics:
            print(f"{title:<44} {before:>7} {after:>7}")
    finally:
        HistoryQueries.tearDownClass()


if __name__ == "__main__":
    if sys.argv[1:] == ["--compare"]:
        compare()
    else:
        unittest.main(verbosity=2)
