package com.livesubtitle.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The floating bar on the three main screens. Home always stays below the other two, so Back leads there. */
class NavBar(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    init {
        inflate(context, R.layout.nav_bar, this)
        setBackgroundResource(R.drawable.nav_bar)
        tab(R.id.navHome, MainActivity::class.java)
        tab(R.id.navHistory, HistoryActivity::class.java)
        tab(R.id.navSettings, SettingsActivity::class.java)
    }

    private fun tab(id: Int, screen: Class<out Activity>) {
        val tab = findViewById<LinearLayout>(id)
        val here = context.javaClass == screen
        tab.isSelected = here
        val icon = tab.getChildAt(0) as ImageView
        icon.imageTintList = ColorStateList.valueOf(context.getColor(if (here) R.color.black else R.color.gray))
        if (here) {
            icon.setBackgroundResource(R.drawable.nav_pill)
            (tab.getChildAt(1) as TextView).setTextColor(context.getColor(R.color.white))
        } else tab.setOnClickListener { open(screen) }
    }

    @Suppress("DEPRECATION") // the replacement needs Android 14
    private fun open(screen: Class<out Activity>) {
        val from = context as Activity
        val intent = Intent(from, screen).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (screen == MainActivity::class.java) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        from.startActivity(intent)
        if (from !is MainActivity) from.finish()
        from.overridePendingTransition(0, 0)
    }
}
