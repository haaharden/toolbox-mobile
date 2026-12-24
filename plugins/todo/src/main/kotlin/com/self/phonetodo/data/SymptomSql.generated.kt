// Generated from contract/symptoms-sqlite.json by desktop/tools/workspace.mjs sync. Do not edit.
package com.self.phonetodo.data

internal object SymptomSql {
    const val schema = 1
    val create = listOf(
        "CREATE TABLE symptoms (\n  id TEXT PRIMARY KEY NOT NULL CHECK(length(id) = 36 AND id NOT GLOB '*[^0-9a-f-]*'),\n  occurred_at TEXT NOT NULL,\n  labels_json TEXT NOT NULL,\n  severity TEXT NOT NULL CHECK(severity IN ('','轻','中','重')),\n  note_json TEXT NOT NULL,\n  created_at INTEGER NOT NULL CHECK(created_at BETWEEN 1 AND 9007199254740991),\n  updated_at INTEGER NOT NULL CHECK(updated_at BETWEEN created_at AND 9007199254740991),\n  deleted_at INTEGER CHECK(deleted_at IS NULL OR deleted_at = updated_at)\n)",
        "CREATE INDEX symptoms_visible_time ON symptoms(occurred_at, created_at, id) WHERE deleted_at IS NULL",
        "PRAGMA user_version = 1",
    )
    const val insert = "INSERT INTO symptoms (id, occurred_at, labels_json, severity, note_json, created_at, updated_at, deleted_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
    const val list = "SELECT id, occurred_at, labels_json, severity, note_json, created_at, updated_at, deleted_at FROM symptoms ORDER BY id"
    const val visible = "SELECT id FROM symptoms WHERE deleted_at IS NULL ORDER BY occurred_at, created_at, id"
    const val version = "PRAGMA user_version"
    const val integrity = "PRAGMA integrity_check"
}
