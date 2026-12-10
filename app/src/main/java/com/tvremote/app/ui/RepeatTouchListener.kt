package com.tvremote.app.ui

import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.tvremote.app.Bg

/** Fires [action] on touch, then repeats it while the finger stays down (volume, D-pad). */
class RepeatTouchListener(private val action: () -> Unit) : View.OnTouchListener {

    private val repeater = object : Runnable {
        override fun run() {
            action()
            Bg.main.postDelayed(this, REPEAT_MS)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.drawableHotspotChanged(e.x, e.y)
                v.isPressed = true
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                action()
                Bg.main.postDelayed(repeater, FIRST_DELAY_MS)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                Bg.main.removeCallbacks(repeater)
                v.isPressed = false
            }
        }
        return true
    }

    companion object {
        private const val FIRST_DELAY_MS = 450L
        private const val REPEAT_MS = 120L
    }
}
