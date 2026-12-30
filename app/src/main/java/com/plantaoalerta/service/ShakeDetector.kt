package com.plantaoalerta.service

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/**
 * Detector de sacudida via acelerômetro para cancelar o alarme com segurança
 * (exige 2 picos > 2.3G dentro de 700ms para evitar disparos acidentais ao pegar o aparelho).
 */
class ShakeDetector(
    context: Context,
    private val onShakeDetected: () -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var lastSpikeTime = 0L
    private var spikeCount = 0
    private var lastTriggerTime = 0L
    private var isRegistered = false

    fun start() {
        if (isRegistered || accelerometer == null) return
        sensorManager?.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI)
        isRegistered = true
        spikeCount = 0
        lastSpikeTime = 0L
    }

    fun stop() {
        if (!isRegistered) return
        sensorManager?.unregisterListener(this)
        isRegistered = false
        spikeCount = 0
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
        val gX = event.values[0] / SensorManager.GRAVITY_EARTH
        val gY = event.values[1] / SensorManager.GRAVITY_EARTH
        val gZ = event.values[2] / SensorManager.GRAVITY_EARTH
        val gForce = sqrt(gX * gX + gY * gY + gZ * gZ)

        val now = System.currentTimeMillis()
        if (gForce >= SHAKE_THRESHOLD_G) {
            if (now - lastTriggerTime < COOLDOWN_MS) return
            if (now - lastSpikeTime > SPIKE_WINDOW_MS) {
                spikeCount = 1
            } else {
                spikeCount += 1
            }
            lastSpikeTime = now

            if (spikeCount >= REQUIRED_SPIKES) {
                lastTriggerTime = now
                spikeCount = 0
                onShakeDetected()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        private const val SHAKE_THRESHOLD_G = 2.35f
        private const val SPIKE_WINDOW_MS = 700L
        private const val COOLDOWN_MS = 1_500L
        private const val REQUIRED_SPIKES = 2
    }
}
