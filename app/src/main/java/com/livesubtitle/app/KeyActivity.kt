package com.livesubtitle.app

import android.os.Bundle
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView

class KeyActivity : Screen(R.layout.activity_key, "Gemini API key") {
    private lateinit var key: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        key = findViewById(R.id.key)
        key.isSaveEnabled = false
        key.setText(settings.apiKey)
        click(R.id.showKey) {
            key.transformationMethod = if (key.transformationMethod == null) PasswordTransformationMethod.getInstance() else null
            key.setSelection(key.text.length)
        }
        click(R.id.checkKey) {
            save()
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(key.windowToken, 0)
            if (settings.apiKey.isEmpty()) return@click status("আগে key বসান", R.color.red)
            status("দেখছি…", R.color.gray)
            KeyCheck().run(settings.apiKey) { result ->
                runOnUiThread {
                    when (result) {
                        KeyCheck.Result.GOOD -> status("✓ key ঠিক আছে, সেভ হয়েছে", R.color.lime)
                        KeyCheck.Result.BAD -> status("✗ এই key কাজ করছে না। আবার কপি করে বসান।", R.color.red)
                        KeyCheck.Result.UNKNOWN -> status("এখন দেখা গেল না। ইন্টারনেট দেখে আবার চেষ্টা করুন।", R.color.red)
                    }
                }
            }
        }
    }

    private fun save() {
        settings.apiKey = key.text.toString().trim()
    }

    override fun onPause() {
        save()
        super.onPause()
    }

    private fun status(text: String, color: Int) = findViewById<TextView>(R.id.keyStatus).run {
        this.text = text
        setTextColor(getColor(color))
        visibility = View.VISIBLE
    }
}
