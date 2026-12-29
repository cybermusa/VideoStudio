package com.livesubtitle.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Session(val id: Long, val startedAt: Long, val languages: String, val lines: Int)
data class Line(val at: Long, val original: String, val translated: String)

class HistoryDb private constructor(context: Context) : SQLiteOpenHelper(context, "history.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE session(id INTEGER PRIMARY KEY AUTOINCREMENT, started INTEGER NOT NULL, languages TEXT NOT NULL)")
        db.execSQL("CREATE TABLE line(id INTEGER PRIMARY KEY AUTOINCREMENT, session INTEGER NOT NULL, at INTEGER NOT NULL, original TEXT NOT NULL, translated TEXT NOT NULL)")
        db.execSQL("CREATE INDEX line_session ON line(session)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun newSession(languages: String): Long = writableDatabase.insertOrThrow("session", null, ContentValues().apply {
        put("started", System.currentTimeMillis())
        put("languages", languages)
    })

    fun addLine(session: Long, original: String, translated: String) {
        writableDatabase.insertOrThrow("line", null, ContentValues().apply {
            put("session", session)
            put("at", System.currentTimeMillis())
            put("original", original)
            put("translated", translated)
        })
    }

    /** Newest first; sessions in which nothing was said are left out. */
    fun sessions(): List<Session> = readableDatabase.rawQuery(
        "SELECT s.id, s.started, s.languages, COUNT(*) FROM session s JOIN line l ON l.session = s.id GROUP BY s.id ORDER BY s.id DESC", null
    ).use { c -> buildList { while (c.moveToNext()) add(Session(c.getLong(0), c.getLong(1), c.getString(2), c.getInt(3))) } }

    fun lines(session: Long): List<Line> = readableDatabase.rawQuery(
        "SELECT at, original, translated FROM line WHERE session = ? ORDER BY id", arrayOf(session.toString())
    ).use { c -> buildList { while (c.moveToNext()) add(Line(c.getLong(0), c.getString(1), c.getString(2))) } }

    fun delete(session: Long) {
        val args = arrayOf(session.toString())
        writableDatabase.delete("line", "session = ?", args)
        writableDatabase.delete("session", "id = ?", args)
    }

    companion object {
        @Volatile private var instance: HistoryDb? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: HistoryDb(context.applicationContext).also { instance = it }
        }
    }
}
