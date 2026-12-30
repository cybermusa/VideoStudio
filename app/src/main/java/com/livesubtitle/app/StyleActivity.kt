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
        val changed = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (bar === size) settings.textSize = value + Settings.MIN_SIZE else settings.shadow = value
                show()
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        }
        size.setOnSeekBarChangeListener(changed)
        shadow.setOnSeekBarChangeListener(changed)
        switch(R.id.showOriginal, R.id.showOriginalRow, settings.showOriginal) { settings.showOriginal = it; show() }
        click(R.id.oneLine) { settings.lines = 1; show() }
        click(R.id.twoLines) { settings.lines = 2; show() }
    }

    override fun onResume() {
        super.onResume()
        show() // the size can also be changed on the subtitle itself
    }

    private fun show() {
        findViewById<SeekBar>(R.id.size).progress = settings.textSize - Settings.MIN_SIZE
        findViewById<SeekBar>(R.id.shadow).progress = settings.shadow
        for ((id, count) in listOf(R.id.oneLine to 1, R.id.twoLines to 2)) findViewById<TextView>(id).run {
            isSelected = settings.lines == count
            setBackgroundResource(if (isSelected) R.drawable.nav_pill else 0)
            setTextColor(getColor(if (isSelected) R.color.black else R.color.gray))
        }
        findViewById<TextView>(R.id.sizeValue).text = "${settings.textSize}"
        findViewById<TextView>(R.id.shadowValue).text = if (settings.shadow == 0) "বন্ধ" else "${settings.shadow}"
        findViewById<HaloText>(R.id.preview).run {
            setLook(settings.textSize, settings.shadow)
            setLines(listOf("তুমি কোথায় যাচ্ছ?", "আমি বাড়ি ফিরছি।").take(settings.lines), if (settings.showOriginal) "Where are you going?" else "")
        }
    }
}
