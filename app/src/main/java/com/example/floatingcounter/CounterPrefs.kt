package com.example.floatingcounter

import android.content.Context
import android.content.SharedPreferences

/**
 * 카운터 숫자, 캐릭터 위치, 크기, 실행 상태를 SharedPreferences에 저장하는 도우미 클래스
 */
object CounterPrefs {
    const val PREFS_NAME = "floating_counter_prefs"

    const val KEY_COUNT = "count"
    const val KEY_POS_X = "pos_x"
    const val KEY_POS_Y = "pos_y"
    const val KEY_HAS_POS = "has_pos"
    const val KEY_SIZE_DP = "size_dp"
    const val KEY_RUNNING = "is_running"
    const val KEY_IMAGE_VERSION = "image_version"

    const val SIZE_SMALL_DP = 72
    const val SIZE_MEDIUM_DP = 92
    const val SIZE_LARGE_DP = 116

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getCount(context: Context): Int = prefs(context).getInt(KEY_COUNT, 0)

    fun setCount(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_COUNT, value.coerceAtLeast(0)).apply()
    }

    fun incrementCount(context: Context): Int {
        val next = getCount(context) + 1
        setCount(context, next)
        return next
    }

    fun hasSavedPosition(context: Context): Boolean = prefs(context).getBoolean(KEY_HAS_POS, false)

    fun getPosX(context: Context): Int = prefs(context).getInt(KEY_POS_X, 0)

    fun getPosY(context: Context): Int = prefs(context).getInt(KEY_POS_Y, 0)

    fun savePosition(context: Context, x: Int, y: Int) {
        prefs(context).edit()
            .putInt(KEY_POS_X, x)
            .putInt(KEY_POS_Y, y)
            .putBoolean(KEY_HAS_POS, true)
            .apply()
    }

    fun getSizeDp(context: Context): Int = prefs(context).getInt(KEY_SIZE_DP, SIZE_MEDIUM_DP)

    fun setSizeDp(context: Context, sizeDp: Int) {
        prefs(context).edit().putInt(KEY_SIZE_DP, sizeDp).apply()
    }

    fun isRunning(context: Context): Boolean = prefs(context).getBoolean(KEY_RUNNING, false)

    fun setRunning(context: Context, running: Boolean) {
        prefs(context).edit().putBoolean(KEY_RUNNING, running).apply()
    }

    fun bumpImageVersion(context: Context) {
        val next = prefs(context).getInt(KEY_IMAGE_VERSION, 0) + 1
        prefs(context).edit().putInt(KEY_IMAGE_VERSION, next).apply()
    }

    fun registerListener(
        context: Context,
        listener: SharedPreferences.OnSharedPreferenceChangeListener
    ) {
        prefs(context).registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(
        context: Context,
        listener: SharedPreferences.OnSharedPreferenceChangeListener
    ) {
        prefs(context).unregisterOnSharedPreferenceChangeListener(listener)
    }
}
