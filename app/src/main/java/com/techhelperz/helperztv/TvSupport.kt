package com.techhelperz.helperztv

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.view.KeyEvent
import android.view.View

/**
 * TV / TV-box / Android TV stick / Fire TV support helpers.
 *
 * One APK serves phones and TVs, so every TV-only behaviour is gated on
 * [isTv] and phone touch behaviour is left untouched. Detection covers
 * proper Android TV (leanback feature or television UI mode) and the
 * many generic TV boxes that report neither: those have no touchscreen
 * and a large landscape screen, which no phone has.
 */
object TvSupport {

    private val teal: Int = Color.parseColor("#00C2A8")

    fun isTv(context: Context): Boolean {
        val pm = context.packageManager
        if (pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) return true
        val config = context.resources.configuration
        if ((config.uiMode and Configuration.UI_MODE_TYPE_MASK) ==
            Configuration.UI_MODE_TYPE_TELEVISION
        ) {
            return true
        }
        // Generic TV box / stick: no touchscreen, big screen.
        return !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) &&
            config.smallestScreenWidthDp >= 540
    }

    /** Low-RAM box/stick (many cheap TV boxes ship 1–2 GB). */
    fun isLowRam(context: Context): Boolean {
        val manager =
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return false
        if (manager.isLowRamDevice) return true
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.totalMem in 1 until 2_200_000_000L
    }

    /** Multi-screen cap: 4 players can OOM/kill a 1–2 GB TV box. */
    fun maxMultiScreens(context: Context): Int =
        if (isLowRam(context)) 2 else 4

    /** Picture-in-picture only where it exists and makes sense (phone). */
    fun hasPip(activity: Activity): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !isTv(activity) &&
            activity.packageManager.hasSystemFeature(
                PackageManager.FEATURE_PICTURE_IN_PICTURE
            )

    /**
     * Notification permission prompts are a phone flow; on TV they either
     * do nothing or block the remote. Never request it there.
     */
    fun shouldRequestNotifications(activity: Activity): Boolean =
        Build.VERSION.SDK_INT >= 33 && !isTv(activity)

    /** TVs are landscape, always. Phones keep their rotation behaviour. */
    fun applyLandscapeIfTv(activity: Activity) {
        if (isTv(activity)) {
            activity.requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
    }

    /**
     * Overscan-safe padding on TV (many TVs crop the edges of the
     * picture), normal padding on phone. Values in dp.
     */
    fun applyOverscanPadding(
        activity: Activity,
        view: View,
        phoneHorizontalDp: Int,
        phoneVerticalDp: Int
    ) {
        if (isTv(activity)) {
            view.setPadding(
                dp(activity, 40), dp(activity, 24),
                dp(activity, 40), dp(activity, 24)
            )
        } else {
            view.setPadding(
                dp(activity, phoneHorizontalDp), dp(activity, phoneVerticalDp),
                dp(activity, phoneHorizontalDp), dp(activity, phoneVerticalDp)
            )
        }
    }

    /**
     * Background with an unmistakable D-pad focus state: teal fill (or
     * [focusedColor]) plus a thick light stroke, so the focused item is
     * obvious from across the room. Used by every programmatic screen
     * (Settings, EPG guide, multi-screen, recordings).
     */
    fun focusBackground(
        context: Context,
        normalColor: Int,
        radiusDp: Int = 10,
        focusedColor: Int = teal
    ): StateListDrawable {
        fun shape(fill: Int, strokeColor: Int, strokeDp: Int): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, radiusDp).toFloat()
                setColor(fill)
                if (strokeDp > 0) setStroke(dp(context, strokeDp), strokeColor)
            }
        return StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused, android.R.attr.state_pressed),
                shape(focusedColor, Color.WHITE, 3)
            )
            addState(
                intArrayOf(android.R.attr.state_focused),
                shape(focusedColor, Color.WHITE, 3)
            )
            addState(
                intArrayOf(android.R.attr.state_pressed),
                shape(normalColor, teal, 2)
            )
            addState(intArrayOf(), shape(normalColor, Color.TRANSPARENT, 0))
        }
    }

    /**
     * Foreground focus ring for views whose background already means
     * something (multi-screen audio-focus tile): transparent normally,
     * thick white/teal border when the remote focus is on it.
     */
    fun focusForeground(context: Context, radiusDp: Int = 6): StateListDrawable {
        fun ring(strokeColor: Int, strokeDp: Int): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, radiusDp).toFloat()
                setColor(Color.TRANSPARENT)
                if (strokeDp > 0) setStroke(dp(context, strokeDp), strokeColor)
            }
        return StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                ring(Color.WHITE, 4)
            )
            addState(intArrayOf(), ring(Color.TRANSPARENT, 0))
        }
    }

    /**
     * Makes a view reachable by remote and visibly grows it while
     * focused. Touch behaviour is unchanged.
     */
    fun makeFocusable(view: View, focusScale: Float = 1.04f) {
        view.isFocusable = true
        view.isFocusableInTouchMode = false
        view.setOnFocusChangeListener { v, hasFocus ->
            val scale = if (hasFocus) focusScale else 1f
            v.animate().scaleX(scale).scaleY(scale).setDuration(120).start()
            v.elevation = if (hasFocus) dp(v.context, 6).toFloat() else 0f
            if (hasFocus) v.bringToFront()
        }
    }

    /**
     * Long-press alternative for remotes: MENU (and INFO where the
     * remote has it) triggers the same action as a touch long-press.
     * Returns a listener to attach to the focusable item.
     */
    fun menuKeyListener(action: () -> Unit): View.OnKeyListener =
        View.OnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN &&
                (keyCode == KeyEvent.KEYCODE_MENU ||
                    keyCode == KeyEvent.KEYCODE_INFO)
            ) {
                action()
                true
            } else {
                false
            }
        }

    /** Requests focus after layout, only on TV (phones keep touch UX). */
    fun requestInitialFocus(activity: Activity, view: View?) {
        if (view == null || !isTv(activity)) return
        view.post { if (view.isShown) view.requestFocus() }
    }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
