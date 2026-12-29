package com.livesubtitle.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Without EXTRA_SESSION: the list of sessions. With it: the lines of that one. */
class HistoryActivity : Activity() {
    private val day = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault())
    private val time = SimpleDateFormat("h:mm:ss a", Locale.getDefault())
    private val session by lazy { intent.getLongExtra(EXTRA_SESSION, 0) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)
        findViewById<ListView>(R.id.list).emptyView = findViewById(R.id.empty)
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        if (session == 0L) {
            findViewById<View>(R.id.share).visibility = View.GONE
            findViewById<TextView>(R.id.delete).text = "সব হিস্টোরি মুছুন"
        }
        findViewById<TextView>(R.id.title).text = intent.getStringExtra(EXTRA_TITLE) ?: "হিস্টোরি"
        findViewById<View>(R.id.share).setOnClickListener { share() }
        findViewById<View>(R.id.delete).setOnClickListener {
            AlertDialog.Builder(this).setMessage(if (session == 0L) "সব হিস্টোরি মুছে ফেলবেন? আর ফেরত আনা যাবে না।" else "এই হিস্টোরি মুছে ফেলবেন?")
                .setPositiveButton("মুছুন") { _, _ ->
                    val db = HistoryDb.get(this)
                    if (session == 0L) {
                        db.sessions().forEach { db.delete(it.id) }
                        showSessions()
                    } else {
                        db.delete(session)
                        finish()
                    }
                }
                .setNegativeButton("না", null).show()
        }
    }

    override fun onResume() {
        super.onResume()
        val db = HistoryDb.get(this)
        val list = findViewById<ListView>(R.id.list)
        if (session != 0L) {
            list.adapter = Rows(db.lines(session).map {
                Row(time.format(Date(it.at)), it.translated, it.original)
            })
        } else showSessions()
    }

    private fun showActions(show: Boolean) {
        findViewById<View>(R.id.actions).visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun showSessions() {
        val list = findViewById<ListView>(R.id.list)
        val sessions = HistoryDb.get(this).sessions()
        list.adapter = Rows(sessions.map { Row("", day.format(Date(it.startedAt)), "${it.languages}  •  ${it.lines} লাইন") })
        showActions(sessions.isNotEmpty())
        list.setOnItemClickListener { _, _, i, _ ->
            startActivity(Intent(this, HistoryActivity::class.java)
                .putExtra(EXTRA_SESSION, sessions[i].id)
                .putExtra(EXTRA_TITLE, day.format(Date(sessions[i].startedAt))))
        }
    }

    private fun share() {
        val text = HistoryDb.get(this).lines(session).joinToString("\n") { "[${time.format(Date(it.at))}] ${it.translated}" }
        // Binder transactions fail near 1 MB; a movie's text is far below this cap.
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text.take(200_000)), null))
    }

    private class Row(val top: String, val main: String, val small: String)

    private inner class Rows(items: List<Row>) : ArrayAdapter<Row>(this, 0, items) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView ?: layoutInflater.inflate(R.layout.row_history, parent, false)
            val item = getItem(position)!!
            row.setBackgroundResource(if (session == 0L) R.drawable.card_tap else R.drawable.panel)
            for ((id, text) in listOf(R.id.time to item.top, R.id.main to item.main, R.id.small to item.small)) {
                row.findViewById<TextView>(id).run {
                    this.text = text
                    visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
                }
            }
            return row
        }
    }

    companion object {
        const val EXTRA_SESSION = "session"
        const val EXTRA_TITLE = "title"
    }
}
