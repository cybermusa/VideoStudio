package com.livesubtitle.app

import android.content.Intent
import android.os.Bundle
import android.widget.TextView

class SettingsActivity : Screen(R.layout.activity_settings, "সেটিংস") {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        click(R.id.style) { startActivity(Intent(this, StyleActivity::class.java)) }
        click(R.id.keyRow) { startActivity(Intent(this, KeyActivity::class.java)) }
        click(R.id.test) {
            startActivity(Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_TEST)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        switch(R.id.fast, R.id.fastRow, settings.fast) { settings.fast = it }
        findViewById<UpdateCard>(R.id.update).always = true
    }

    override fun onResume() {
        super.onResume()
        findViewById<TextView>(R.id.styleValue).text = "${settings.lines} লাইন, সাইজ ${settings.textSize}"
        findViewById<TextView>(R.id.keyHint).text = if (settings.apiKey.isEmpty()) "বসানো হয়নি" else "বসানো আছে"
        Updater.check(this, byUser = false)
        Updater.resumed(this)
    }
}
