package com.example.parallaxwallpaper

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler

/**
 * TYPE_ROTATION_VECTOR から端末の傾きを読み取り、-1〜1 に正規化した値を提供する。
 *
 * - 登録した瞬間の姿勢を「基準（ニュートラル）」とし、そこからの差分を傾きとして扱う。
 *   → 寝転んでいても机に置いていても、見ている姿勢が中心になる。
 * - 生の値にはローパスフィルター（指数移動平均）をかけてセンサーノイズによる震えを除去する。
 * - 基準姿勢はゆっくりと現在の姿勢に追従させ、持ち方を変えても数秒で中心に戻るようにする。
 */
class TiltSensor(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val currentMatrix = FloatArray(9)
    private val referenceMatrix = FloatArray(9)
    private val angleChange = FloatArray(3)
    private var hasReference = false

    // 基準からの角度差（ラジアン）。基準をゆっくり動かすため差分を積算して保持する
    private var referencePitch = 0f
    private var referenceRoll = 0f

    /** ローパスフィルター後の傾き（-1〜1）。x: 左右、y: 前後 */
    @Volatile var tiltX = 0f
        private set
    @Volatile var tiltY = 0f
        private set

    val isAvailable: Boolean get() = rotationSensor != null

    /** センサーを登録する。イベントは [handler] のスレッドで受け取る（描画スレッドと同じにしてロック不要にする）。 */
    fun start(handler: Handler) {
        val sensor = rotationSensor ?: return
        hasReference = false
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME, handler)
    }

    /** センサーの登録を解除する（非表示時のバッテリー節約）。 */
    fun stop() {
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return

        SensorManager.getRotationMatrixFromVector(currentMatrix, event.values)

        if (!hasReference) {
            currentMatrix.copyInto(referenceMatrix)
            referencePitch = 0f
            referenceRoll = 0f
            hasReference = true
            return
        }

        // 基準姿勢から現在姿勢までの回転角 [azimuth, pitch, roll]
        SensorManager.getAngleChange(angleChange, currentMatrix, referenceMatrix)
        val pitch = angleChange[1]
        val roll = angleChange[2]

        // 基準をゆっくりドリフトさせる：差分の一部を「基準のオフセット」に吸収していく
        referencePitch += (pitch - referencePitch) * RECENTER_ALPHA
        referenceRoll += (roll - referenceRoll) * RECENTER_ALPHA

        val rawX = normalize(roll - referenceRoll)
        val rawY = normalize(pitch - referencePitch)

        // ローパスフィルター（指数移動平均）: out = out + α(in - out)
        tiltX += (rawX - tiltX) * LOW_PASS_ALPHA
        tiltY += (rawY - tiltY) * LOW_PASS_ALPHA
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    /** 角度（ラジアン）を ±MAX_TILT_RAD の範囲で -1〜1 に正規化する。 */
    private fun normalize(angle: Float): Float = (angle / MAX_TILT_RAD).coerceIn(-1f, 1f)

    companion object {
        /** これ以上傾けても動きが増えない角度（約25度） */
        private const val MAX_TILT_RAD = 0.436f

        /** ローパス係数。小さいほど滑らか（ただし遅れる）。SENSOR_DELAY_GAME(約50Hz)前提 */
        private const val LOW_PASS_ALPHA = 0.12f

        /** 基準姿勢が現在の持ち方に追従する速さ。約50Hzで 0.004 → 時定数 約5秒 */
        private const val RECENTER_ALPHA = 0.004f
    }
}
