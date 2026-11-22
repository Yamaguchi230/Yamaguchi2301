package com.example.parallaxwallpaper

import android.content.Context
import android.content.SharedPreferences

/**
 * 設定値（奥行きの強さ）の保存と読み出し。
 * 設定画面と壁紙エンジンは同じプロセスで動くので、SharedPreferences の変更リスナーで即時反映できる。
 */
object WallpaperPrefs {
    private const val FILE_NAME = "parallax_prefs"
    const val KEY_DEPTH = "depth_multiplier"

    const val MIN_DEPTH = 0.5f
    const val MAX_DEPTH = 2.0f
    const val DEFAULT_DEPTH = 1.0f

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    fun getDepth(context: Context): Float =
        prefs(context).getFloat(KEY_DEPTH, DEFAULT_DEPTH).coerceIn(MIN_DEPTH, MAX_DEPTH)

    fun setDepth(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_DEPTH, value.coerceIn(MIN_DEPTH, MAX_DEPTH)).apply()
    }
}
