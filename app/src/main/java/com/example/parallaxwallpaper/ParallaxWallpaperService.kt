package com.example.parallaxwallpaper

import android.content.SharedPreferences
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.Surface
import android.view.SurfaceHolder
import kotlin.math.exp
import kotlin.math.max

/**
 * 3D パララックス効果のライブ壁紙。
 *
 * スレッド構成：
 *  - Engine のコールバック（onVisibilityChanged など）はメインスレッドで呼ばれる
 *  - 描画とセンサーイベントの受信は専用の HandlerThread（描画スレッド）で行う
 *    → 傾き値・ビットマップ・レイアウト情報はすべて描画スレッドだけが触るのでロック不要
 *  - Surface の破棄だけはメインスレッドと競合するため [surfaceLock] で保護する
 */
class ParallaxWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = ParallaxEngine()

    inner class ParallaxEngine : Engine(), SharedPreferences.OnSharedPreferenceChangeListener {

        private val renderThread = HandlerThread("ParallaxRender").apply { start() }
        private val handler = Handler(renderThread.looper)

        private val tiltSensor = TiltSensor(this@ParallaxWallpaperService)
        private val renderer = ParallaxRenderer(resources)

        private val surfaceLock = Any()
        private var surfaceAvailable = false      // surfaceLock で保護
        private var useHardwareCanvas = true      // 描画スレッドのみ

        // 以下は描画スレッドのみで使用
        private var running = false
        private var nextFrameTime = 0.0           // 端数を蓄積して正確に 60fps を保つ
        private var lastFrameTime = 0L
        private var smoothX = 0f
        private var smoothY = 0f

        private val frameRunnable = object : Runnable {
            override fun run() {
                if (!running) return
                drawFrame()
                // 60fps 固定のスケジューリング（遅れが溜まらないよう基準時刻から加算）
                val now = SystemClock.uptimeMillis()
                nextFrameTime += FRAME_INTERVAL_MS
                if (nextFrameTime < now) nextFrameTime = now + FRAME_INTERVAL_MS
                handler.postAtTime(this, nextFrameTime.toLong())
            }
        }

        // -----------------------------------------------------------------------------------------
        // ライフサイクル
        // -----------------------------------------------------------------------------------------

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(false)

            val prefs = WallpaperPrefs.prefs(this@ParallaxWallpaperService)
            prefs.registerOnSharedPreferenceChangeListener(this)
            val depth = WallpaperPrefs.getDepth(this@ParallaxWallpaperService)

            val metrics = resources.displayMetrics
            val maxSide = max(metrics.widthPixels, metrics.heightPixels)
            handler.post {
                renderer.setDepth(depth)
                renderer.loadBitmaps(maxSide)
            }
        }

        override fun onDestroy() {
            WallpaperPrefs.prefs(this@ParallaxWallpaperService)
                .unregisterOnSharedPreferenceChangeListener(this)
            tiltSensor.stop()
            handler.post {
                running = false
                handler.removeCallbacks(frameRunnable)
                renderer.release()
            }
            renderThread.quitSafely()
            super.onDestroy()
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            synchronized(surfaceLock) { surfaceAvailable = true }
            // Android 11 以降：60fps で描画することをシステムに伝える（可変リフレッシュレート端末向け）
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { holder.surface.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) }
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            handler.post {
                renderer.setSurfaceSize(width, height)
                drawFrame()   // 非表示中でも最新のサイズで1枚描いておく
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            // 描画中のフレームが終わるのを待ってから Surface を手放す
            synchronized(surfaceLock) { surfaceAvailable = false }
            stopRendering()
            super.onSurfaceDestroyed(holder)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (visible) {
                startRendering()
            } else {
                // バッテリー節約：センサー登録解除＋描画ループ停止
                stopRendering()
            }
        }

        // -----------------------------------------------------------------------------------------
        // 描画ループ制御
        // -----------------------------------------------------------------------------------------

        private fun startRendering() {
            tiltSensor.start(handler)
            handler.post {
                if (running) return@post
                running = true
                // smoothX/Y はリセットしない：再表示時に基準姿勢が取り直されても、
                // ローパスで元の位置からなめらかに中央へ戻る
                lastFrameTime = SystemClock.uptimeMillis()
                nextFrameTime = lastFrameTime.toDouble()
                handler.removeCallbacks(frameRunnable)
                handler.post(frameRunnable)
            }
        }

        private fun stopRendering() {
            tiltSensor.stop()
            handler.post {
                running = false
                handler.removeCallbacks(frameRunnable)
            }
        }

        override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
            if (key == WallpaperPrefs.KEY_DEPTH) {
                val depth = WallpaperPrefs.getDepth(this@ParallaxWallpaperService)
                handler.post {
                    renderer.setDepth(depth)
                    if (!running) drawFrame()
                }
            }
        }

        // -----------------------------------------------------------------------------------------
        // 1フレームの描画（描画スレッド）
        // -----------------------------------------------------------------------------------------

        private fun drawFrame() {
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastFrameTime).coerceIn(0L, 100L)) / 1000f
            lastFrameTime = now

            // センサー側のローパスに加え、フレームレートに依存しない指数平滑化で
            // 約50Hzのセンサー更新と60fpsの描画のズレによるカクつきを吸収する
            val k = 1f - exp(-dt / SMOOTHING_TIME_SEC)
            smoothX += (tiltSensor.tiltX - smoothX) * k
            smoothY += (tiltSensor.tiltY - smoothY) * k

            synchronized(surfaceLock) {
                if (!surfaceAvailable) return
                val holder = surfaceHolder
                var canvas: Canvas? = null
                try {
                    canvas = lockCanvas(holder)
                    if (canvas != null) renderer.draw(canvas, smoothX, smoothY, now)
                } finally {
                    if (canvas != null) {
                        runCatching { holder.unlockCanvasAndPost(canvas) }
                    }
                }
            }
        }

        /** 可能ならハードウェアアクセラレーションされた Canvas を使い、失敗したらソフトウェアに戻す */
        private fun lockCanvas(holder: SurfaceHolder): Canvas? {
            if (useHardwareCanvas) {
                try {
                    return holder.lockHardwareCanvas()
                } catch (e: Exception) {
                    useHardwareCanvas = false
                }
            }
            return try {
                holder.lockCanvas()
            } catch (e: Exception) {
                null
            }
        }
    }

    companion object {
        private const val FRAME_INTERVAL_MS = 1000.0 / 60.0  // 60fps
        private const val SMOOTHING_TIME_SEC = 0.08f       // 描画側の平滑化の時定数
    }
}
