package com.livesubtitle.app

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.Switch
import android.widget.TextView

/** What the smaller screens share: a title, a back button and rows that can be tapped. */
abstract class Screen(private val layout: Int, private val title: String) : Activity() {
    protected lateinit var settings: Settings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        setContentView(layout)
        findViewById<TextView>(R.id.title).text = title
        findViewById<View>(R.id.back)?.setOnClickListener { finish() } // the main screens have none
    }

    protected fun click(id: Int, action: () -> Unit) = findViewById<View>(id).setOnClickListener { action() }

    protected fun switch(id: Int, row: Int, on: Boolean, changed: (Boolean) -> Unit) {
        val switch = findViewById<Switch>(id)
        switch.isSaveEnabled = false // the saved settings are the only source
        switch.isChecked = on
        switch.setOnCheckedChangeListener { _, value -> changed(value) }
        click(row) { switch.toggle() }
    }
}
