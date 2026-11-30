package com.geminikeyboard.ime

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: PrefsManager
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var micStatusLabel: TextView
    private lateinit var apiKeyInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var baseUrlInput: EditText
    private lateinit var customPromptInput: EditText
    private lateinit var testResultLabel: TextView

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        updateMicStatus()
        Toast.makeText(
            this,
            if (granted) "مجوز میکروفون تایید شد." else "مجوز میکروفون رد شد.",
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PrefsManager(this)
        setContentView(buildUi())
        updateMicStatus()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiScope.cancel()
    }

    private fun buildUi(): View {
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(24), dp(20), dp(36))
        }

        container.addView(titleText("تنظیمات Gemini Keyboard v2"))
        container.addView(subtitleText("کیبورد هوشمند فارسی/انگلیسی با تایپ صوتی چندحالته و OCR تصویری"))

        // 1. Permissions & IME
        container.addView(sectionHeader("۱. مجوزها و فعال‌سازی کیبورد"))
        micStatusLabel = subtitleText("")
        container.addView(micStatusLabel)

        container.addView(actionButton("اعطای مجوز میکروفون") {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        })
        container.addView(actionButton("فعال‌سازی کیبورد در تنظیمات اندروید") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        container.addView(actionButton("انتخاب Gemini Keyboard") {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        })
        container.addView(actionButton("📷 تست ابزار استخراج متن از تصویر (OCR)") {
            startActivity(Intent(this, OcrActivity::class.java))
        })

        // 2. API Key
        container.addView(sectionHeader("۲. کلید API گوگل استودیو"))
        apiKeyInput = EditText(this).apply {
            hint = "AIza..."
            setText(prefs.apiKey)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        container.addView(apiKeyInput)

        container.addView(actionButton("دریافت کلید API از Google AI Studio") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
        })

        // 3. Model Selection
        container.addView(sectionHeader("۳. انتخاب مدل Gemini"))
        val modelSpinner = Spinner(this)
        val presets = PrefsManager.RECOMMENDED_MODELS + "مدل دلخواه..."
        modelSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, presets)
        val currentIdx = PrefsManager.RECOMMENDED_MODELS.indexOf(prefs.modelId)
        modelSpinner.setSelection(if (currentIdx >= 0) currentIdx else presets.lastIndex)
        container.addView(modelSpinner)

        modelInput = EditText(this).apply {
            hint = "نام مدل (مثلاً gemini-3.5-flash-lite)"
            setText(prefs.modelId)
        }
        container.addView(modelInput)

        modelSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (pos < PrefsManager.RECOMMENDED_MODELS.size) {
                    modelInput.setText(PrefsManager.RECOMMENDED_MODELS[pos])
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // 4. Default AI Voice Mode
        container.addView(sectionHeader("۴. مود پیش‌فرض تایپ صوتی (از نوار کیبورد هم قابل تغییر است)"))
        val modes = AiVoiceMode.entries
        val modeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                modes.map { "${it.shortLabel} — ${it.fullLabel}" }
            )
            setSelection(modes.indexOf(prefs.voiceMode).coerceAtLeast(0))
        }
        container.addView(modeSpinner)

        customPromptInput = EditText(this).apply {
            hint = "پرامپت دلخواه برای مود «دلخواه»..."
            setText(prefs.customPrompt)
            visibility = if (prefs.voiceMode == AiVoiceMode.CUSTOM) View.VISIBLE else View.GONE
        }
        container.addView(customPromptInput)

        modeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val chosen = modes[pos]
                prefs.voiceMode = chosen
                customPromptInput.visibility =
                    if (chosen == AiVoiceMode.CUSTOM) View.VISIBLE else View.GONE
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        // 5. Keyboard Behavior
        container.addView(sectionHeader("۵. رفتار و قابلیت‌های کیبورد"))

        container.addView(Switch(this).apply {
            text = "کلید Enter در چت‌ها فقط خط جدید بزند (پیام ارسال نشود)"
            isChecked = prefs.enterAlwaysNewlineInChats
            setOnCheckedChangeListener { _, checked -> prefs.enterAlwaysNewlineInChats = checked }
        })

        container.addView(Switch(this).apply {
            text = "فعال‌سازی جسچر تایپینگ (کشیدن انگشت روی حروف)"
            isChecked = prefs.gestureTypingEnabled
            setOnCheckedChangeListener { _, checked -> prefs.gestureTypingEnabled = checked }
        })

        container.addView(Switch(this).apply {
            text = "حالت فقط صوتی (استفاده کنار کیبورد دیفالت گوشی)"
            isChecked = prefs.voiceOnlyMode
            setOnCheckedChangeListener { _, checked -> prefs.voiceOnlyMode = checked }
        })

        container.addView(Switch(this).apply {
            text = "بازگشت خودکار به کیبورد قبلی بعد از تایپ صوتی"
            isChecked = prefs.autoSwitchBackAfterVoice
            setOnCheckedChangeListener { _, checked -> prefs.autoSwitchBackAfterVoice = checked }
        })

        container.addView(Switch(this).apply {
            text = "لرزش ملایم هنگام لمس کلیدها"
            isChecked = prefs.hapticFeedback
            setOnCheckedChangeListener { _, checked -> prefs.hapticFeedback = checked }
        })

        // 6. Base URL
        container.addView(sectionHeader("۶. آدرس پایه API (اختیاری برای پروکسی)"))
        baseUrlInput = EditText(this).apply {
            hint = PrefsManager.DEFAULT_BASE_URL
            setText(prefs.baseUrl)
        }
        container.addView(baseUrlInput)

        // Save & Test
        container.addView(actionButton("ذخیره تنظیمات") {
            saveInputs()
            Toast.makeText(this, "تنظیمات ذخیره شد.", Toast.LENGTH_SHORT).show()
        })

        testResultLabel = subtitleText("")
        container.addView(actionButton("تست اتصال به Gemini API") {
            saveInputs()
            testResultLabel.text = "در حال تست اتصال..."
            uiScope.launch {
                val res = GeminiApiClient.testConnection(prefs.apiKey, prefs.modelId, prefs.baseUrl)
                testResultLabel.text = when (res) {
                    is TranscriptionResult.Success -> "✅ اتصال برقرار است! پاسخ مدل: ${res.text}"
                    is TranscriptionResult.Error -> "❌ ${res.message}"
                }
            }
        })
        container.addView(testResultLabel)

        scroll.addView(container)
        return scroll
    }

    private fun saveInputs() {
        prefs.apiKey = apiKeyInput.text.toString()
        prefs.modelId = modelInput.text.toString()
        prefs.baseUrl = baseUrlInput.text.toString()
        prefs.customPrompt = customPromptInput.text.toString()
    }

    private fun updateMicStatus() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        micStatusLabel.text = if (granted) {
            "وضعیت مجوز میکروفون: ✅ فعال"
        } else {
            "وضعیت مجوز میکروفون: ❌ غیرفعال (برای تایپ صوتی الزامی است)"
        }
    }

    private fun titleText(text: String) = TextView(this).apply {
        this.text = text
        textSize = 22f
        setPadding(0, 0, 0, dp(4))
    }

    private fun subtitleText(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setPadding(0, dp(2), 0, dp(10))
    }

    private fun sectionHeader(text: String) = TextView(this).apply {
        this.text = text
        textSize = 15.5f
        setPadding(0, dp(16), 0, dp(6))
    }

    private fun actionButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
