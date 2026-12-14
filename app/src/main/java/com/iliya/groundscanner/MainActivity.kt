package com.iliya.groundscanner

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class MainActivity : Activity(), SensorEventListener {
    private lateinit var sensorManager: SensorManager
    private var magneticSensor: Sensor? = null
    private lateinit var magneticText: TextView
    private lateinit var deltaText: TextView
    private lateinit var statusText: TextView
    private var baseline: Float? = null
    private var audioTrack: AudioTrack? = null
    @Volatile private var soundRunning = false
    private var soundThread: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        magneticSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(0xFF101310.toInt())
        }
        fun heading(text: String, size: Float = 22f) = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(0xFFE4C995.toInt())
            setPadding(0, 12, 0, 8)
        }
        fun body(text: String) = TextView(this).apply {
            this.text = text
            textSize = 16f
            setTextColor(0xFFF5F1E8.toInt())
            setPadding(0, 6, 0, 6)
        }

        root.addView(heading("ILIYA GROUND SCANNER", 25f))
        root.addView(body("تحلیل‌گر میدان مغناطیسی گوشی"))
        magneticText = body("میدان مغناطیسی: در انتظار داده سنسور")
        deltaText = body("تغییر نسبت به مبنا: ---")
        statusText = body(
            if (magneticSensor == null) "این گوشی سنسور مغناطیسی ندارد."
            else "سنسور مغناطیسی آماده است."
        )
        root.addView(magneticText)
        root.addView(deltaText)
        root.addView(statusText)

        val baselineButton = Button(this).apply {
            text = "ثبت مقدار مبنا"
            setOnClickListener {
                latestMagnitude?.let {
                    baseline = it
                    statusText.text = "مقدار مبنا ثبت شد."
                } ?: run { statusText.text = "هنوز داده‌ای از سنسور دریافت نشده است." }
            }
        }
        root.addView(baselineButton)

        root.addView(heading("مولد موج آزمایشی"))
        val waveSpinner = Spinner(this)
        val waveNames = listOf("سینوسی", "مربعی", "مثلثی", "اره‌ای", "اره‌ای معکوس")
        waveSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, waveNames)
        root.addView(waveSpinner)

        val frequencyInput = EditText(this).apply {
            hint = "فرکانس (Hz)؛ نمونه: 440"
            setHintTextColor(0xFFB8B8B8.toInt())
            setTextColor(0xFFF5F1E8.toInt())
            setSingleLine(true)
            inputType = 8194
            setText("440")
        }
        root.addView(frequencyInput)
        root.addView(WaveView(this))

        val soundButton = Button(this).apply {
            text = "پخش آزمایشی صوت"
            setOnClickListener {
                if (soundRunning) {
                    stopSound()
                    text = "پخش آزمایشی صوت"
                } else {
                    val f = frequencyInput.text.toString().toDoubleOrNull()
                    if (f == null || f < 20.0 || f > 18000.0) {
                        statusText.text = "برای خروجی صوتی، فرکانس باید بین 20 تا 18000 هرتز باشد."
                    } else {
                        startSound(f)
                        text = "توقف صوت"
                    }
                }
            }
        }
        root.addView(soundButton)
        root.addView(heading("محدودیت‌های اندازه‌گیری"))
        root.addView(body("این برنامه فقط تغییرات میدان مغناطیسی را با سنسور گوشی اندازه می‌گیرد."))
        root.addView(body("گوشی به‌تنهایی قادر به تشخیص حفره زیر خاک یا شناسایی قطعی طلا، مس و نقره نیست."))
        root.addView(body("خروجی صوتی برای راه‌اندازی سیم‌پیچ مناسب نیست. اتصال سخت‌افزار واقعی به ماژول جانبی نیاز دارد."))

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private var latestMagnitude: Float? = null

    override fun onResume() {
        super.onResume()
        magneticSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onPause() {
        sensorManager.unregisterListener(this)
        stopSound()
        super.onPause()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_MAGNETIC_FIELD) return
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val magnitude = sqrt(x * x + y * y + z * z)
        latestMagnitude = magnitude
        magneticText.text = "میدان مغناطیسی: %.2f µT".format(magnitude)
        val base = baseline
        deltaText.text = if (base == null) "تغییر نسبت به مبنا: ابتدا مبنا را ثبت کنید."
        else "تغییر نسبت به مبنا: %+.2f µT".format(magnitude - base)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun startSound(frequency: Double) {
        stopSound()
        val sampleRate = 44100
        val bufferSize = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)
        audioTrack = AudioTrack(
            AudioManager.STREAM_MUSIC,
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize,
            AudioTrack.MODE_STREAM
        )
        soundRunning = true
        audioTrack?.play()
        soundThread = Thread {
            val buffer = ShortArray(1024)
            var phase = 0.0
            val step = 2.0 * PI * frequency / sampleRate
            while (soundRunning) {
                for (i in buffer.indices) {
                    buffer[i] = (sin(phase) * 5000).toInt().toShort()
                    phase += step
                    if (phase >= 2.0 * PI) phase -= 2.0 * PI
                }
                audioTrack?.write(buffer, 0, buffer.size)
            }
        }.also { it.start() }
    }

    private fun stopSound() {
        soundRunning = false
        try { soundThread?.join(200) } catch (_: InterruptedException) { }
        soundThread = null
        try { audioTrack?.stop() } catch (_: Exception) { }
        audioTrack?.release()
        audioTrack = null
    }

    private class WaveView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFC9A66B.toInt()
            strokeWidth = 4f
            style = Paint.Style.STROKE
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val path = Path()
            val mid = height / 2f
            val amp = height * 0.32f
            for (i in 0..width) {
                val angle = i.toFloat() / width.coerceAtLeast(1) * 4f * PI.toFloat()
                val y = mid - sin(angle) * amp
                if (i == 0) path.moveTo(i.toFloat(), y) else path.lineTo(i.toFloat(), y)
            }
            canvas.drawPath(path, paint)
        }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(
                MeasureSpec.getSize(widthMeasureSpec),
                130
            )
        }
    }
}
