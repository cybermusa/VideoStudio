package com.livesubtitle.app

import android.os.Bundle
import android.widget.SeekBar
import android.widget.TextView

/** Changes are saved, and shown on a running subtitle, while the slider moves. */
class StyleActivity : Screen(R.layout.activity_style, "সাবটাইটেল স্টাইল") {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val size = findViewById<SeekBar>(R.id.size)
        val shadow = findViewById<SeekBar>(R.id.shadow)
        size.isSaveEnabled = false
        shadow.isSaveEnabled = false
        size.progress = settings.textSize - MIN_SIZE
        shadow.progress = settings.shadow
        val changed = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                settings.textSize = size.progress + MIN_SIZE
                settings.shadow = shadow.progress
                show()
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        }
        size.setOnSeekBarChangeListener(changed)
        shadow.setOnSeekBarChangeListener(changed)
        switch(R.id.showOriginal, R.id.showOriginalRow, settings.showOriginal) { settings.showOriginal = it; show() }
        show()
    }

    private fun show() {
        findViewById<TextView>(R.id.sizeValue).text = "${settings.textSize}"
        findViewById<TextView>(R.id.shadowValue).text = if (settings.shadow == 0) "বন্ধ" else "${settings.shadow}"
        findViewById<HaloText>(R.id.preview).run {
            setLook(settings.textSize, settings.shadow)
            setLines(listOf("তুমি কোথায় যাচ্ছ?", "আমি বাড়ি ফিরছি।"), if (settings.showOriginal) "Where are you going?" else "")
        }
    }

    private companion object {
        const val MIN_SIZE = 14
    }
}
