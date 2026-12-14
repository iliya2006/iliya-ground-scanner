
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
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class MainActivity : Activity(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private var magneticSensor: Sensor? = null

    private lateinit var magneticText: TextView
    private lateinit var deltaText: TextView
    private lateinit var statusText: TextView
    private lateinit var generatorStatus: TextView
    private lateinit var frequencyInput: EditText
    private lateinit var waveSpinner: Spinner
    private lateinit var waveView: WaveView
    private lateinit var soundButton: Button

    private var baseline: Float? = null
    private var latestMagnitude: Float? = null

    private var audioTrack: AudioTrack? = null

    @Volatile
    private var soundRunning = false

    private var soundThread: Thread? = null

    private var selectedWave = 0
    private var selectedFrequency = 440.0

    private val waveNames = listOf(
        "سینوسی",
        "مربعی",
        "مثلثی",
        "دندانه‌اره‌ای",
        "دندانه‌اره‌ای معکوس"
    )

    private val gold = 0xFFC9A66B.toInt()
    private val lightGold = 0xFFE4C995.toInt()
    private val white = 0xFFF5F1E8.toInt()
    private val background = 0xFF101310.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        sensorManager =
            getSystemService(Context.SENSOR_SERVICE) as SensorManager

        magneticSensor =
            sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 24)
            setBackgroundColor(background)
        }

        fun heading(text: String, size: Float = 21f): TextView {
            return TextView(this).apply {
                this.text = text
                textSize = size
                setTextColor(lightGold)
                setPadding(0, 14, 0, 8)
            }
        }

        fun body(text: String): TextView {
            return TextView(this).apply {
                this.text = text
                textSize = 16f
                setTextColor(white)
                setPadding(0, 7, 0, 7)
            }
        }

        root.addView(heading("ILIYA GROUND SCANNER", 25f))
        root.addView(body("سامانه تحلیل میدان مغناطیسی"))

        root.addView(heading("اطلاعات سنسور"))

        magneticText = body("میدان مغناطیسی: در انتظار داده")
        deltaText = body("تغییر نسبت به مبنا: ---")

        statusText = body(
            if (magneticSensor == null)
                "سنسور مغناطیسی در این گوشی موجود نیست."
            else
                "سنسور مغناطیسی آماده است."
        )

        root.addView(magneticText)
        root.addView(deltaText)
        root.addView(statusText)

        val baselineButton = Button(this).apply {
            text = "ثبت مقدار مبنا"
            setOnClickListener {
                latestMagnitude?.let {
                    baseline = it
                    statusText.text = "مقدار مبنا با موفقیت ثبت شد."
                    updateDelta(it)
                } ?: run {
                    statusText.text = "هنوز داده‌ای از سنسور دریافت نشده است."
                }
            }
        }

        root.addView(baselineButton)

        val resetButton = Button(this).apply {
            text = "پاک کردن مقدار مبنا"
            setOnClickListener {
                baseline = null
                deltaText.text = "تغییر نسبت به مبنا: ابتدا مبنا را ثبت کنید."
                statusText.text = "مقدار مبنا پاک شد."
            }
        }

        root.addView(resetButton)

        root.addView(heading("مولد موج آزمایشی"))

        root.addView(body("انتخاب شکل موج"))

        waveSpinner = Spinner(this)

        waveSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            waveNames
        )

        root.addView(waveSpinner)

        root.addView(body("فرکانس شبیه‌سازی (۱ تا ۱۸۰۰۰ هرتز)"))

        frequencyInput = EditText(this).apply {
            hint = "فرکانس به هرتز"
            setText("440")
            setTextColor(white)
            setHintTextColor(0xFFAAAAAA.toInt())
            setSingleLine(true)
            inputType = 8194
        }

        root.addView(frequencyInput)

        waveView = WaveView(this)
        root.addView(waveView)

        generatorStatus = body("موج سینوسی | فرکانس: 440 Hz")
        root.addView(generatorStatus)

        waveSpinner.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {

                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    selectedWave = position
                    updateGenerator()
                }

                override fun onNothingSelected(
                    parent: AdapterView<*>?
                ) = Unit
            }

        frequencyInput.addTextChangedListener(object : TextWatcher {

            override fun beforeTextChanged(
                s: CharSequence?,
                start: Int,
                count: Int,
                after: Int
            ) = Unit

            override fun onTextChanged(
                s: CharSequence?,
                start: Int,
                before: Int,
                count: Int
            ) {
                val value = s.toString().toDoubleOrNull()

                if (value != null && value in 1.0..18000.0) {
                    selectedFrequency = value
                    updateGenerator()
                }
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        soundButton = Button(this).apply {
            text = "شروع پخش آزمایشی"
            setOnClickListener {
                if (soundRunning) {
                    stopSound()
                    text = "شروع پخش آزمایشی"
                    generatorStatus.text = "پخش صوت متوقف شد."
                } else {
                    startSelectedSound()
                }
            }
        }

        root.addView(soundButton)

        root.addView(heading("راهنمای استفاده"))

        root.addView(body(
            "۱. شکل موج موردنظر را انتخاب کنید."
        ))

        root.addView(body(
            "۲. فرکانس را بین ۱ تا ۱۸۰۰۰ هرتز تنظیم کنید."
        ))

        root.addView(body(
            "۳. نمودار شکل موج انتخابی را مشاهده کنید."
        ))

        root.addView(body(
            "۴. برای شنیدن خروجی، فرکانس مجاز صوتی را انتخاب کنید."
        ))

        root.addView(heading("محدودیت‌های فنی"))

        root.addView(body(
            "این نسخه تغییرات میدان مغناطیسی را با سنسور داخلی گوشی اندازه‌گیری می‌کند."
        ))

        root.addView(body(
            "اندازه‌گیری مغناطیسی گوشی به‌تنهایی قابلیت تشخیص قطعی حفره یا نوع فلز زیر خاک را ندارد."
        ))

        root.addView(body(
            "خروجی صوتی گوشی برای راه‌اندازی سیم‌پیچ یا تجهیزات قدرت مناسب نیست. اتصال سخت‌افزار به مدار جانبی محافظت‌شده نیاز دارد."
        ))

        val scroll = ScrollView(this).apply {
            addView(root)
        }

        setContentView(scroll)
    }

    private fun updateDelta(value: Float) {
        val base = baseline

        deltaText.text =
            if (base == null) {
                "تغییر نسبت به مبنا: ابتدا مبنا را ثبت کنید."
            } else {
                "تغییر نسبت به مبنا: %+.2f µT".format(value - base)
            }
    }

    private fun updateGenerator() {
        val value = frequencyInput.text.toString().toDoubleOrNull()

        if (value != null && value in 1.0..18000.0) {
            selectedFrequency = value
        }

        waveView.setWave(selectedWave)

        generatorStatus.text =
            "${waveNames[selectedWave]} | فرکانس: ${selectedFrequency.toInt()} Hz"
    }

    private fun startSelectedSound() {
        val frequency =
            frequencyInput.text.toString().toDoubleOrNull()

        if (frequency == null || frequency !in 20.0..18000.0) {
            generatorStatus.text =
                "فرکانس صوتی باید بین ۲۰ تا ۱۸۰۰۰ هرتز باشد."
            return
        }

        try {
            startSound(frequency, selectedWave)
            soundButton.text = "توقف صوت"
            generatorStatus.text =
                "در حال پخش ${waveNames[selectedWave]} با ${frequency.toInt()} Hz"
        } catch (e: Exception) {
            stopSound()
            soundButton.text = "شروع پخش آزمایشی"
            generatorStatus.text = "خطا در راه‌اندازی خروجی صوتی."
        }
    }

    override fun onResume() {
        super.onResume()

        magneticSensor?.let {
            sensorManager.registerListener(
                this,
                it,
                SensorManager.SENSOR_DELAY_GAME
            )
        }
    }

    override fun onPause() {
        sensorManager.unregisterListener(this)
        stopSound()
        soundButton.text = "شروع پخش آزمایشی"
        super.onPause()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_MAGNETIC_FIELD) return

        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]

        val magnitude = sqrt(x * x + y * y + z * z)

        latestMagnitude = magnitude

        magneticText.text =
            "میدان مغناطیسی: %.2f µT".format(magnitude)

        updateDelta(magnitude)
    }

    override fun onAccuracyChanged(
        sensor: Sensor?,
        accuracy: Int
    ) = Unit

    private fun waveSample(phase: Double, type: Int): Double {
        val p = phase - kotlin.math.floor(phase)

        return when (type) {
            0 -> sin(2.0 * PI * p)

            1 -> if (p < 0.5) 1.0 else -1.0

            2 -> 1.0 - 4.0 * abs(p - 0.5)

            3 -> 2.0 * p - 1.0

            4 -> 1.0 - 2.0 * p

            else -> sin(2.0 * PI * p)
        }
    }

    private fun startSound(
        frequency: Double,
        waveType: Int
    ) {
        stopSound()

        val sampleRate = 44100

        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (minBuffer <= 0) {
            throw IllegalStateException("Audio buffer unavailable")
        }

        val bufferSize = maxOf(minBuffer, 4096)

        val track = AudioTrack(
            AudioManager.STREAM_MUSIC,
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize,
            AudioTrack.MODE_STREAM
        )

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            throw IllegalStateException("AudioTrack initialization failed")
        }

        audioTrack = track

        soundRunning = true
        track.play()

        soundThread = Thread {
            val buffer = ShortArray(1024)
            var phase = 0.0
            val step = frequency / sampleRate

            while (soundRunning) {
                for (i in buffer.indices) {
                    val sample = waveSample(phase, waveType)
                    buffer[i] = (sample * 5000).toInt().toShort()

                    phase += step

                    if (phase >= 1.0) {
                        phase -= 1.0
                    }
                }

                if (!soundRunning) break

                val result = track.write(
                    buffer,
                    0,
                    buffer.size
                )

                if (result < 0) break
            }
        }.also {
            it.start()
        }
    }

    private fun stopSound() {
        soundRunning = false

        try {
            soundThread?.join(300)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }

        soundThread = null

        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
        } catch (_: Exception) {
        }

        audioTrack?.release()
        audioTrack = null
    }

    private class WaveView(context: Context) : View(context) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFC9A66B.toInt()
            strokeWidth = 4f
            style = Paint.Style.STROKE
        }

        private var waveType = 0

        fun setWave(type: Int) {
            waveType = type
            invalidate()
        }

        private fun sample(p: Float): Float {
            val phase = p - kotlin.math.floor(p)

            return when (waveType) {
                0 -> sin(2.0 * PI * phase).toFloat()

                1 -> if (phase < 0.5f) 1f else -1f

                2 -> 1f - 4f * abs(phase - 0.5f)

                3 -> 2f * phase - 1f

                4 -> 1f - 2f * phase

                else -> sin(2.0 * PI * phase).toFloat()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)

            val path = Path()
            val mid = height / 2f
            val amplitude = height * 0.32f

            for (i in 0..width) {
                val phase = i.toFloat() / width.coerceAtLeast(1) * 2f

                val y = mid - sample(phase) * amplitude

                if (i == 0) {
                    path.moveTo(i.toFloat(), y)
                } else {
                    path.lineTo(i.toFloat(), y)
                }
            }

            canvas.drawPath(path, paint)
        }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int
        ) {
            setMeasuredDimension(
                MeasureSpec.getSize(widthMeasureSpec),
                160
            )
        }
    }
}
