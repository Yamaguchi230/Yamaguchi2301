package com.example.parallaxwallpaper

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 3枚のレイヤー（背景・光・前景）＋前景のドロップシャドウを Canvas に描画する。
 * すべてのメソッドは描画スレッドから呼ぶこと（スレッドセーフではない）。
 *
 * 移動量は「画面幅 × レイヤー係数 × 奥行きの強さ × 傾き(-1〜1)」。
 * 背景と光は傾きと同じ方向、前景は逆方向に動くことで、前景が手前に浮き出て見える。
 */
class ParallaxRenderer(private val resources: Resources) {

    private var background: Bitmap? = null
    private var glow: Bitmap? = null
    private var foreground: Bitmap? = null

    /** 前景のアルファ値をぼかしたシャドウ用ビットマップ（ALPHA_8、縮小版） */
    private var shadow: Bitmap? = null
    /** extractAlpha が返す、シャドウの元画像に対するオフセット（縮小版の座標系） */
    private val shadowOffset = IntArray(2)
    /** シャドウ生成に使った縮小版前景の幅（画面座標への換算用） */
    private var shadowSourceWidth = 1

    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var depth = WallpaperPrefs.DEFAULT_DEPTH

    // 傾きゼロのときの各レイヤーの描画位置（画面中央に center-crop）
    private val backgroundRect = RectF()
    private val glowRect = RectF()
    private val foregroundRect = RectF()
    private val shadowRect = RectF()
    private val tmpRect = RectF()

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        // 光は「スクリーン」合成にして、背景を自然に明るくする
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        // ALPHA_8 ビットマップはペイントの色で塗られる
        color = Color.argb(SHADOW_ALPHA, 0, 0, 0)
    }

    // ---------------------------------------------------------------------------------------------
    // セットアップ
    // ---------------------------------------------------------------------------------------------

    /** 画像を読み込む。[maxSide] は画面の長辺。必要以上に大きい画像は縮小して読み込みメモリを節約する。 */
    fun loadBitmaps(maxSide: Int) {
        release()
        // 背景・光はオーバースキャン（はみ出し分）が必要なので少し大きめに読み込む
        background = decode(R.drawable.background, (maxSide * 1.6f).roundToInt())
        glow = decode(R.drawable.glow, (maxSide * 1.6f).roundToInt())
        foreground = decode(R.drawable.foreground, maxSide)
        shadow = foreground?.let { buildShadow(it) }
        updateLayout()
    }

    fun setSurfaceSize(width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        updateLayout()
    }

    fun setDepth(value: Float) {
        depth = value.coerceIn(WallpaperPrefs.MIN_DEPTH, WallpaperPrefs.MAX_DEPTH)
        updateLayout()
    }

    fun release() {
        background?.recycle(); background = null
        glow?.recycle(); glow = null
        foreground?.recycle(); foreground = null
        shadow?.recycle(); shadow = null
    }

    // ---------------------------------------------------------------------------------------------
    // 描画
    // ---------------------------------------------------------------------------------------------

    /**
     * 1フレーム分を描画する。
     * @param tiltX 左右の傾き（-1〜1、平滑化済み）
     * @param tiltY 前後の傾き（-1〜1、平滑化済み）
     * @param timeMs アニメーション用の時刻（ミリ秒）
     */
    fun draw(canvas: Canvas, tiltX: Float, tiltY: Float, timeMs: Long) {
        canvas.drawColor(Color.BLACK)
        if (surfaceWidth == 0) return

        val unit = surfaceWidth * depth   // 移動量の基準（画面幅 × 奥行きの強さ）

        // 1) 背景：傾きと同じ方向に 5%
        background?.let {
            drawShifted(canvas, it, backgroundRect, tiltX * unit * BACKGROUND_FACTOR, tiltY * unit * BACKGROUND_FACTOR, bitmapPaint)
        }

        // 2) 光：同じ方向に 12%、4秒周期で不透明度 70〜100% を呼吸するように明滅
        glow?.let {
            glowPaint.alpha = (breathingAlpha(timeMs) * 255).roundToInt()
            drawShifted(canvas, it, glowRect, tiltX * unit * GLOW_FACTOR, tiltY * unit * GLOW_FACTOR, glowPaint)
        }

        // 前景の移動量：背景と逆方向に 25%
        val fgDx = -tiltX * unit * FOREGROUND_FACTOR
        val fgDy = -tiltY * unit * FOREGROUND_FACTOR

        // 3) ドロップシャドウ：前景より「奥の面」にあるので前景ほどは動かない。
        //    傾けるほど前景とシャドウの距離が開き、画面から浮いているように見える。
        shadow?.let {
            val baseOffsetY = surfaceWidth * SHADOW_BASE_OFFSET
            drawShifted(canvas, it, shadowRect, fgDx * SHADOW_FOLLOW, fgDy * SHADOW_FOLLOW + baseOffsetY, shadowPaint)
        }

        // 4) 前景
        foreground?.let {
            drawShifted(canvas, it, foregroundRect, fgDx, fgDy, bitmapPaint)
        }
    }

    private fun drawShifted(canvas: Canvas, bitmap: Bitmap, base: RectF, dx: Float, dy: Float, paint: Paint) {
        tmpRect.set(base)
        tmpRect.offset(dx, dy)
        canvas.drawBitmap(bitmap, null, tmpRect, paint)
    }

    /** 0.7〜1.0 を 4 秒周期で往復する、なめらかな正弦波 */
    private fun breathingAlpha(timeMs: Long): Float {
        val phase = (timeMs % BREATH_PERIOD_MS).toFloat() / BREATH_PERIOD_MS
        val wave = (sin(2.0 * PI * phase).toFloat() + 1f) / 2f   // 0〜1
        return GLOW_MIN_ALPHA + (1f - GLOW_MIN_ALPHA) * wave
    }

    // ---------------------------------------------------------------------------------------------
    // レイアウト計算
    // ---------------------------------------------------------------------------------------------

    private fun updateLayout() {
        if (surfaceWidth == 0 || surfaceHeight == 0) return
        val w = surfaceWidth.toFloat()
        val h = surfaceHeight.toFloat()

        // 背景と光は、最大まで傾けても端が見えないよう「最大移動量 × 2」だけ大きく配置する
        background?.let {
            val over = w * depth * BACKGROUND_FACTOR * 2f
            centerCrop(it, w + over, h + over, backgroundRect)
        }
        glow?.let {
            val over = w * depth * GLOW_FACTOR * 2f
            centerCrop(it, w + over, h + over, glowRect)
        }
        // 前景は透過PNGなので画面サイズに合わせるだけ（はみ出しても問題ない）
        foreground?.let { fg ->
            centerCrop(fg, w, h, foregroundRect)
            shadow?.let { sh ->
                // 縮小版の座標系 → 画面座標系へ変換
                val scale = foregroundRect.width() / shadowSourceWidth
                val left = foregroundRect.left + shadowOffset[0] * scale
                val top = foregroundRect.top + shadowOffset[1] * scale
                shadowRect.set(left, top, left + sh.width * scale, top + sh.height * scale)
            }
        }
    }

    /** ビットマップを (targetW × targetH) の領域に center-crop で収めた矩形を、画面中央基準で求める */
    private fun centerCrop(bitmap: Bitmap, targetW: Float, targetH: Float, out: RectF) {
        val scale = max(targetW / bitmap.width, targetH / bitmap.height)
        val bw = bitmap.width * scale
        val bh = bitmap.height * scale
        val cx = surfaceWidth / 2f
        val cy = surfaceHeight / 2f
        out.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
    }

    // ---------------------------------------------------------------------------------------------
    // 画像の読み込み・シャドウ生成
    // ---------------------------------------------------------------------------------------------

    /** 解像度に応じて inSampleSize を決めて読み込む。res/drawable の密度スケーリングは無効にする。 */
    private fun decode(resId: Int, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inScaled = false
        }
        BitmapFactory.decodeResource(resources, resId, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2

        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeResource(resources, resId, opts)
    }

    /**
     * 前景のアルファチャンネルをぼかしてシャドウを作る。
     * 毎フレームぼかすと重いので、起動時に縮小版で一度だけ生成し、描画時に拡大して使う
     * （拡大することで、さらに柔らかい影になる）。
     */
    private fun buildShadow(fg: Bitmap): Bitmap? {
        val sw = max(1, (fg.width * SHADOW_DOWNSCALE).roundToInt())
        val sh = max(1, (fg.height * SHADOW_DOWNSCALE).roundToInt())
        val small = Bitmap.createScaledBitmap(fg, sw, sh, true)
        shadowSourceWidth = sw
        val blurRadius = max(sw, sh) * SHADOW_BLUR_RATIO
        val blurPaint = Paint().apply { maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL) }
        val result = small.extractAlpha(blurPaint, shadowOffset)
        if (small !== fg) small.recycle()
        return result
    }

    companion object {
        // 画面幅に対する最大移動量（奥行き 1.0 倍、最大まで傾けたとき）
        private const val BACKGROUND_FACTOR = 0.05f
        private const val GLOW_FACTOR = 0.12f
        private const val FOREGROUND_FACTOR = 0.25f

        // 光の呼吸アニメーション
        private const val BREATH_PERIOD_MS = 4000L
        private const val GLOW_MIN_ALPHA = 0.70f

        // ドロップシャドウ
        private const val SHADOW_ALPHA = 140              // 影の濃さ（0〜255）
        private const val SHADOW_DOWNSCALE = 0.25f        // 1/4 サイズでぼかし処理
        private const val SHADOW_BLUR_RATIO = 0.03f       // 縮小画像の長辺に対するぼかし半径
        private const val SHADOW_BASE_OFFSET = 0.035f     // 常に少し下へずらす量（画面幅比）
        private const val SHADOW_FOLLOW = 0.55f           // 前景の動きにどれだけ追従するか
    }
}
