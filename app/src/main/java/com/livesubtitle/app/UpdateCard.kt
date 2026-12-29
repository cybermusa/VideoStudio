package com.livesubtitle.app

import android.app.Activity
import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/** Shows the state of [Updater] with its one button. On the home screen it appears only when there is news. */
class UpdateCard(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    /** Also show the version when there is nothing to do (settings screen). */
    var always = false
        set(value) {
            field = value
            refresh()
        }
    private val listener: () -> Unit = ::refresh

    init {
        orientation = VERTICAL
        inflate(context, R.layout.update_card, this)
        findViewById<Button>(R.id.updateButton).setOnClickListener {
            when (Updater.state) {
                is UpdateState.Available, is UpdateState.Failed -> Updater.start(context as Activity)
                else -> Updater.check(context, byUser = true)
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Updater.listeners += listener
        refresh()
    }

    override fun onDetachedFromWindow() {
        Updater.listeners -= listener
        super.onDetachedFromWindow()
    }

    private fun refresh() {
        val s = Updater.state
        val (title, text, button) = when (s) {
            is UpdateState.Available -> Triple("নতুন ভার্সন ${s.release.name} এসেছে", s.release.notes, "আপডেট করুন")
            is UpdateState.Downloading -> Triple("ডাউনলোড হচ্ছে… ${s.percent}%", "", "")
            is UpdateState.Installing -> Triple("ইনস্টল হচ্ছে…", "অ্যাপ নিজে থেকে একবার বন্ধ হবে", "")
            is UpdateState.Failed -> Triple(if (s.release == null) "আপডেট দেখা গেল না" else "আপডেট হলো না", "ইন্টারনেট দেখে আবার চেষ্টা করুন", "আবার চেষ্টা করুন")
            UpdateState.Checking -> Triple("নতুন ভার্সন খুঁজছি…", "", "")
            UpdateState.Latest -> Triple("ভার্সন ${Updater.installedName(context)}", "এটাই সবচেয়ে নতুন", "আপডেট দেখুন")
            UpdateState.None -> Triple("ভার্সন ${Updater.installedName(context)}", "", "আপডেট দেখুন")
        }
        val news = s is UpdateState.Available || s is UpdateState.Downloading || s is UpdateState.Installing ||
            s is UpdateState.Failed && s.release != null
        visibility = if (always || news) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.updateTitle).text = title
        findViewById<TextView>(R.id.updateText).show(text)
        findViewById<Button>(R.id.updateButton).run {
            show(button)
            setBackgroundResource(if (news) R.drawable.btn_lime else R.drawable.btn_outline)
            setTextColor(context.getColor(if (news) R.color.black else R.color.white))
        }
        findViewById<ProgressBar>(R.id.updateProgress).run {
            visibility = if (s is UpdateState.Downloading) View.VISIBLE else View.GONE
            if (s is UpdateState.Downloading) progress = s.percent
        }
        if (isAttachedToWindow && isShown) Updater.takeScreen()?.let { runCatching { context.startActivity(it) } }
    }

    private fun TextView.show(value: String) {
        text = value
        visibility = if (value.isEmpty()) View.GONE else View.VISIBLE
    }
}
