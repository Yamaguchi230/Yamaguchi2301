package com.example.parallaxwallpaper

import android.app.Activity
import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 奥行きの強さ（0.5倍〜2倍）を調整するシンプルな設定画面。
 * AndroidX を使わず、プラットフォーム標準の Activity / SeekBar だけで構成している。
 */
class SettingsActivity : Activity() {

    private lateinit var valueText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        valueText = findViewById(R.id.depthValue)
        val seekBar = findViewById<SeekBar>(R.id.depthSeekBar)

        // SeekBar は整数なので 0.05 刻みのステップ数で表現する（0 → 0.5倍、30 → 2.0倍）
        seekBar.max = ((WallpaperPrefs.MAX_DEPTH - WallpaperPrefs.MIN_DEPTH) / STEP).roundToInt()
        val current = WallpaperPrefs.getDepth(this)
        seekBar.progress = ((current - WallpaperPrefs.MIN_DEPTH) / STEP).roundToInt()
        showValue(current)

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                val depth = progressToDepth(progress)
                showValue(depth)
                // 保存すると壁紙エンジンのリスナーが受け取り、プレビューに即時反映される
                if (fromUser) WallpaperPrefs.setDepth(this@SettingsActivity, depth)
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })

        findViewById<Button>(R.id.setWallpaperButton).setOnClickListener { openWallpaperPicker() }
    }

    private fun progressToDepth(progress: Int): Float = WallpaperPrefs.MIN_DEPTH + progress * STEP

    private fun showValue(depth: Float) {
        valueText.text = String.format(Locale.US, "%.2f×", depth)
    }

    /** この壁紙のプレビュー画面を直接開く。対応していない端末では一般的なピッカーにフォールバック。 */
    private fun openWallpaperPicker() {
        val direct = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(this, ParallaxWallpaperService::class.java)
        )
        try {
            startActivity(direct)
        } catch (e: ActivityNotFoundException) {
            try {
                startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (e2: ActivityNotFoundException) {
                Toast.makeText(this, R.string.no_picker, Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val STEP = 0.05f
    }
}
