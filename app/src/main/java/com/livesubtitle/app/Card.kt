package com.livesubtitle.app

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout

/** A rounded box of rows. The touch effect of a row stays inside the rounded corners. */
open class Card(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    init {
        clipToOutline = true
    }
}
