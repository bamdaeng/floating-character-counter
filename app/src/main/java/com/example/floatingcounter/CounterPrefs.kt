package com.example.floatingcounter

import android.content.Context
import android.content.SharedPreferences

/**
 * 카운터 숫자, 캐릭터 위치, 크기, 점프·쓰다듬기 강도, 말풍선 대사, 실행 상태를 저장하는 도우미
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
    const val KEY_JUMP_INTERVAL_SEC = "jump_interval_sec"
    const val KEY_JUMP_HEIGHT_DP = "jump_height_dp"
    const val KEY_PET_INTENSITY_DEG = "pet_intensity_deg"
    const val KEY_SPEECH_ENABLED = "speech_enabled"
    const val KEY_SPEECH_LINES = "speech_lines"

    const val MIN_SIZE_DP = 50
    const val MAX_SIZE_DP = 240
    const val DEFAULT_SIZE_DP = 90

    const val MIN_JUMP_INTERVAL_SEC = 0 // 0 = 점프 끄기
    const val MAX_JUMP_INTERVAL_SEC = 20
    const val DEFAULT_JUMP_INTERVAL_SEC = 5

    const val MIN_JUMP_HEIGHT_DP = 5
    const val MAX_JUMP_HEIGHT_DP = 60
    const val DEFAULT_JUMP_HEIGHT_DP = 20

    const val MIN_PET_INTENSITY_DEG = 5
    const val MAX_PET_INTENSITY_DEG = 35
    const val DEFAULT_PET_INTENSITY_DEG = 16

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

    fun getSizeDp(context: Context): Int =
        prefs(context).getInt(KEY_SIZE_DP, DEFAULT_SIZE_DP).coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)

    fun setSizeDp(context: Context, sizeDp: Int) {
        prefs(context).edit().putInt(KEY_SIZE_DP, sizeDp.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)).apply()
    }

    fun getJumpIntervalSec(context: Context): Int =
        prefs(context).getInt(KEY_JUMP_INTERVAL_SEC, DEFAULT_JUMP_INTERVAL_SEC)
            .coerceIn(MIN_JUMP_INTERVAL_SEC, MAX_JUMP_INTERVAL_SEC)

    fun setJumpIntervalSec(context: Context, seconds: Int) {
        prefs(context).edit()
            .putInt(KEY_JUMP_INTERVAL_SEC, seconds.coerceIn(MIN_JUMP_INTERVAL_SEC, MAX_JUMP_INTERVAL_SEC))
            .apply()
    }

    fun getJumpHeightDp(context: Context): Int =
        prefs(context).getInt(KEY_JUMP_HEIGHT_DP, DEFAULT_JUMP_HEIGHT_DP)
            .coerceIn(MIN_JUMP_HEIGHT_DP, MAX_JUMP_HEIGHT_DP)

    fun setJumpHeightDp(context: Context, heightDp: Int) {
        prefs(context).edit()
            .putInt(KEY_JUMP_HEIGHT_DP, heightDp.coerceIn(MIN_JUMP_HEIGHT_DP, MAX_JUMP_HEIGHT_DP))
            .apply()
    }

    fun getPetIntensityDeg(context: Context): Int =
        prefs(context).getInt(KEY_PET_INTENSITY_DEG, DEFAULT_PET_INTENSITY_DEG)
            .coerceIn(MIN_PET_INTENSITY_DEG, MAX_PET_INTENSITY_DEG)

    fun setPetIntensityDeg(context: Context, deg: Int) {
        prefs(context).edit()
            .putInt(KEY_PET_INTENSITY_DEG, deg.coerceIn(MIN_PET_INTENSITY_DEG, MAX_PET_INTENSITY_DEG))
            .apply()
    }

    fun isSpeechEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SPEECH_ENABLED, true)

    fun setSpeechEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SPEECH_ENABLED, enabled).apply()
    }

    fun getSpeechLinesRaw(context: Context): String =
        prefs(context).getString(KEY_SPEECH_LINES, "") ?: ""

    fun getSpeechLineList(context: Context): List<String> =
        getSpeechLinesRaw(context)
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

    fun setSpeechLinesRaw(context: Context, raw: String) {
        val cleaned = raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        prefs(context).edit().putString(KEY_SPEECH_LINES, cleaned).apply()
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
