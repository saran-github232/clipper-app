package com.genzlabs.clipperstudio.ui.common

import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding

/**
 * Android 15+ Edge-to-Edge & responsive cutout/inset helper.
 * Ensures every screen fits edge-to-edge cleanly without overlapping status bar,
 * display cutout/notch, gesture navigation bar, or soft keyboard (IME).
 */
object EdgeToEdgeHelper {

    fun enableDarkEdgeToEdge(activity: ComponentActivity) {
        activity.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
    }

    fun applySystemBarInsets(
        view: View,
        applyTop: Boolean = true,
        applyBottom: Boolean = true,
        applySides: Boolean = true,
        includeIme: Boolean = false,
    ) {
        val initialLeft = view.paddingLeft
        val initialTop = view.paddingTop
        val initialRight = view.paddingRight
        val initialBottom = view.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(view) { v, windowInsets ->
            val mask = WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or
                if (includeIme) WindowInsetsCompat.Type.ime() else 0
            val bars = windowInsets.getInsets(mask)
            v.updatePadding(
                left = initialLeft + if (applySides) bars.left else 0,
                top = initialTop + if (applyTop) bars.top else 0,
                right = initialRight + if (applySides) bars.right else 0,
                bottom = initialBottom + if (applyBottom) bars.bottom else 0,
            )
            windowInsets
        }
        ViewCompat.requestApplyInsets(view)
    }
}
