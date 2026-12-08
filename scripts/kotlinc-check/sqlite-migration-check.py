#!/usr/bin/env python3
"""Offline SQLite checks for Hyoukan migrations 71/72; no SQLDelight generation or Gradle."""
from __future__ import annotations

import sqlite3
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MIGRATIONS = ROOT / "data/src/main/sqldelight/tachiyomi/migrations"


def migration(name: str) -> str:
    return (MIGRATIONS / name).read_text(encoding="utf-8")


def check_category_exclusion() -> None:
    db = sqlite3.connect(":memory:")
    db.executescript(
        """
        CREATE TABLE category(id INTEGER NOT NULL PRIMARY KEY);
        INSERT INTO category(id) VALUES (1);
        """
    )
    db.executescript(migration("71.sqm"))
    (existing_value,) = db.execute("SELECT exclude_from_all FROM category WHERE id = 1").fetchone()
    assert existing_value == 0, "existing subcategories must remain included in All"
    db.execute("UPDATE category SET exclude_from_all = 1 WHERE id = 1")
    (updated_value,) = db.execute("SELECT exclude_from_all FROM category WHERE id = 1").fetchone()
    assert updated_value == 1
    db.execute("UPDATE category SET exclude_from_all = 0 WHERE id = 1")
    assert db.execute("SELECT exclude_from_all FROM category WHERE id = 1").fetchone()[0] == 0
    db.close()
    print("ok: migration 71 adds non-null default-off exclude_from_all without changing existing rows")


def check_page_bookmarks() -> None:
    db = sqlite3.connect(":memory:")
    db.execute("PRAGMA foreign_keys = ON")
    db.executescript(
        """
        CREATE TABLE manga(id INTEGER NOT NULL PRIMARY KEY);
        CREATE TABLE chapter(
            id INTEGER NOT NULL PRIMARY KEY,
            manga_id INTEGER NOT NULL,
            FOREIGN KEY(manga_id) REFERENCES manga(id) ON DELETE CASCADE
        );
        INSERT INTO manga(id) VALUES (1), (2);
        INSERT INTO chapter(id, manga_id) VALUES (10, 1), (11, 1), (12, 2);
        """
    )
    db.executescript(migration("72.sqm"))

    db.execute("INSERT INTO page_bookmark(manga_id, chapter_id, page_index) VALUES (1, 10, 0)")
    db.execute("INSERT OR IGNORE INTO page_bookmark(manga_id, chapter_id, page_index) VALUES (1, 10, 0)")
    count = db.execute("SELECT count(*) FROM page_bookmark").fetchone()[0]
    assert count == 1, "manga + chapter + page identity must deduplicate"

    db.execute("INSERT INTO page_bookmark(manga_id, chapter_id, page_index) VALUES (1, 10, 1)")
    db.execute("INSERT INTO page_bookmark(manga_id, chapter_id, page_index) VALUES (1, 11, 0)")
    assert db.execute("SELECT count(*) FROM page_bookmark WHERE manga_id = 1").fetchone()[0] == 3
    assert db.execute("SELECT count(*) FROM page_bookmark WHERE manga_id = 2").fetchone()[0] == 0

    for invalid in [(1, 10, -1), (999, 10, 0), (1, 999, 0)]:
        try:
            db.execute("INSERT INTO page_bookmark(manga_id, chapter_id, page_index) VALUES (?, ?, ?)", invalid)
        except sqlite3.IntegrityError:
            pass
        else:
            raise AssertionError(f"invalid page bookmark accepted: {invalid}")

    db.execute("DELETE FROM page_bookmark WHERE manga_id = 1 AND chapter_id = 10 AND page_index = 1")
    assert db.execute("SELECT count(*) FROM page_bookmark WHERE chapter_id = 10").fetchone()[0] == 1
    db.execute("DELETE FROM chapter WHERE id = 10")
    assert db.execute("SELECT count(*) FROM page_bookmark WHERE chapter_id = 10").fetchone()[0] == 0
    db.execute("DELETE FROM manga WHERE id = 1")
    assert db.execute("SELECT count(*) FROM page_bookmark WHERE manga_id = 1").fetchone()[0] == 0
    assert db.execute("PRAGMA foreign_key_check").fetchall() == []
    assert db.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
    db.close()
    print("ok: migration 72 stable key, uniqueness, validation, explicit delete, cascade, integrity")


if __name__ == "__main__":
    check_category_exclusion()
    check_page_bookmarks()
