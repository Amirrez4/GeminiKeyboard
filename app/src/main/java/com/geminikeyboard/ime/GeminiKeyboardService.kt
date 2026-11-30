package com.geminikeyboard.ime

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

class GeminiKeyboardService : InputMethodService() {

    private lateinit var prefs: PrefsManager
    private val recorder = AudioRecorderHelper()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val liveCommitMutex = Mutex()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootLayout: LinearLayout? = null
    private var keysWrapper: FrameLayout? = null
    private var keysContainer: LinearLayout? = null
    private var swipeTrailView: SwipeTrailView? = null
    private var voicePanelContainer: LinearLayout? = null
    private var emojiPanelContainer: LinearLayout? = null
    private var modePickerBar: HorizontalScrollView? = null
    private var suggestionBar: LinearLayout? = null
    private var cursorZoomBar: TextView? = null

    private var statusText: TextView? = null
    private var modeChipBtn: TextView? = null
    private var micToolbarBtn: TextView? = null
    private var cancelVoiceBtn: TextView? = null
    private var bigMicBtn: TextView? = null

    private var currentLanguagePersian = true
    private var currentMode = KeyboardMode.PERSIAN
    private var isEmojiOpen = false
    private var isEmojiSearching = false
    private var isModePickerOpen = false
    private var isProcessingVoice = false
    private var forceShowFullKeyboard = false
    private var recordingSeconds = 0
    private var currentWordBuffer = StringBuilder()

    // Emoji panel state
    private var activeEmojiCatId = "smileys"
    private var emojiSearchQuery = ""
    private var emojiGrid: GridLayout? = null
    private var skinToneBar: LinearLayout? = null
    private var emojiSearchBar: LinearLayout? = null
    private var emojiSearchDisplay: TextView? = null
    private var emojiSearchResultsRow: LinearLayout? = null

    // Gesture typing state
    private val keyHitBoxes = ArrayList<KeyHitBox>()
    private val gesturePath = ArrayList<PointF>()
    private var isSwiping = false
    private var swipeStartX = 0f
    private var swipeStartY = 0f

    // Spacebar cursor glide state
    private var isSpaceCursorActive = false
    private var spaceLastX = 0f
    private var spaceMoved = false

    private val timerRunnable = object : Runnable {
        override fun run() {
            if (recorder.isRecording) {
                recordingSeconds++
                val mins = recordingSeconds / 60
                val secs = recordingSeconds % 60
                val modeTag = if (prefs.voiceMode.isLiveStreaming) "⚡ زنده" else prefs.voiceMode.shortLabel
                statusText?.text = String.format("🎙️ %s %02d:%02d", modeTag, mins, secs)
                mainHandler.postDelayed(this, 1000)
            }
        }
    }

    private val repeatDeleteRunnable = object : Runnable {
        override fun run() {
            deleteBackward()
            mainHandler.postDelayed(this, 60)
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsManager(this)
    }

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@GeminiKeyboardService, R.color.kb_bg))
            setPadding(dp(4), dp(4), dp(4), dp(8))
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        rootLayout = root

        // 1. Top Toolbar
        root.addView(buildToolbar())

        // 2. Inline AI Mode Picker Bar (expandable)
        val pickerBar = buildModePickerBar()
        modePickerBar = pickerBar
        root.addView(pickerBar)

        // 3. Cursor Magnified Preview Bar (shown while gliding on Spacebar)
        val zoomBar = TextView(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#1D2636"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        cursorZoomBar = zoomBar
        root.addView(zoomBar)

        // 4. Gesture / Suggestion Strip
        val sugBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(ContextCompat.getColor(this@GeminiKeyboardService, R.color.kb_strip_bg))
            visibility = View.GONE
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        suggestionBar = sugBar
        root.addView(sugBar)

        // 4b. Live Emoji Search Strip (active when searching emojis using the keyboard keys)
        val eSearchBar = buildEmojiSearchStrip()
        emojiSearchBar = eSearchBar
        root.addView(eSearchBar)

        // 5. Keys container wrapped with SwipeTrailView for gesture typing
        val wrapper = object : FrameLayout(this) {
            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                if (!prefs.gestureTypingEnabled || isEmojiOpen) return false
                if (currentMode !in listOf(
                        KeyboardMode.PERSIAN, KeyboardMode.PERSIAN_SHIFT,
                        KeyboardMode.ENGLISH, KeyboardMode.ENGLISH_SHIFT
                    )
                ) return false

                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        // Only start swipe tracking if touch starts on an alphabet key
                        if (findHitKey(ev.x, ev.y) != null) {
                            swipeStartX = ev.x
                            swipeStartY = ev.y
                            gesturePath.clear()
                            gesturePath.add(PointF(ev.x, ev.y))
                            isSwiping = false
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (gesturePath.isNotEmpty()) {
                            val dist = kotlin.math.hypot(ev.x - swipeStartX, ev.y - swipeStartY)
                            if (dist > dp(22)) {
                                isSwiping = true
                                gesturePath.add(PointF(ev.x, ev.y))
                                swipeTrailView?.setTrail(gesturePath)
                                return true
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        isSwiping = false
                        gesturePath.clear()
                        swipeTrailView?.clear()
                    }
                }
                return false
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (!isSwiping) return super.onTouchEvent(event)
                when (event.action) {
                    MotionEvent.ACTION_MOVE -> {
                        gesturePath.add(PointF(event.x, event.y))
                        swipeTrailView?.setTrail(gesturePath)
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        gesturePath.add(PointF(event.x, event.y))
                        finishGestureSwipe()
                        isSwiping = false
                        gesturePath.clear()
                        swipeTrailView?.clear()
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        isSwiping = false
                        gesturePath.clear()
                        swipeTrailView?.clear()
                        return true
                    }
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        keysWrapper = wrapper

        val keysBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        keysContainer = keysBox
        wrapper.addView(keysBox)

        val trail = SwipeTrailView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        swipeTrailView = trail
        wrapper.addView(trail)
        root.addView(wrapper)

        // 6. Rich Emoji Panel (Telegram-style with search + skin tone)
        val emojiBox = buildEmojiPanel()
        emojiPanelContainer = emojiBox
        root.addView(emojiBox)

        // 7. Voice-Only Panel
        val voiceBox = buildVoiceOnlyPanel()
        voicePanelContainer = voiceBox
        root.addView(voiceBox)

        refreshUiMode()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        forceShowFullKeyboard = false
        isEmojiOpen = false
        isEmojiSearching = false
        emojiSearchQuery = ""
        currentWordBuffer.clear()
        refreshUiMode()

        // If user just returned from Gemini OCR with extracted text, commit it automatically!
        val ocrText = prefs.pendingOcrText
        if (!ocrText.isNullOrBlank()) {
            prefs.pendingOcrText = null
            currentInputConnection?.commitText(ocrText, 1)
            statusText?.text = "✅ متن تصویر درج شد"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        recorder.cancel()
        serviceScope.cancel()
    }

    private fun buildToolbar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@GeminiKeyboardService, R.color.kb_toolbar_bg))
            setPadding(dp(4), dp(5), dp(4), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }

        // Settings
        bar.addView(createToolbarButton("⚙️") { openSettings() })
        // Camera / Gallery OCR
        bar.addView(createToolbarButton("📷") { openOcrActivity() })
        // Emoji panel toggle
        bar.addView(createToolbarButton("😀") {
            forceShowFullKeyboard = true
            isEmojiOpen = !isEmojiOpen
            refreshUiMode()
        })

        // Mode switcher chip
        val modeBtn = TextView(this).apply {
            text = prefs.voiceMode.shortLabel
            setTextColor(Color.parseColor("#E3ECFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            setBackgroundResource(R.drawable.mode_pill_bg)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(4) }
            setOnClickListener {
                performHaptic()
                isModePickerOpen = !isModePickerOpen
                modePickerBar?.visibility = if (isModePickerOpen) View.VISIBLE else View.GONE
            }
        }
        modeChipBtn = modeBtn
        bar.addView(modeBtn)

        // Status text
        val status = TextView(this).apply {
            text = "آماده"
            setTextColor(Color.parseColor("#B0B8C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
        }
        statusText = status
        bar.addView(status)

        // Cancel recording
        val cancelBtn = createToolbarButton("✖️") { cancelVoiceRecording() }.apply {
            visibility = View.GONE
        }
        cancelVoiceBtn = cancelBtn
        bar.addView(cancelBtn)

        // Gemini Mic Button
        val micBtn = TextView(this).apply {
            text = "🎙️"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setBackgroundResource(R.drawable.key_accent_bg)
            setOnClickListener { toggleVoiceRecording() }
        }
        micToolbarBtn = micBtn
        bar.addView(micBtn)

        return bar
    }

    private fun buildModePickerBar(): HorizontalScrollView {
        val scroll = HorizontalScrollView(this).apply {
            visibility = View.GONE
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#161920"))
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        for (mode in AiVoiceMode.entries) {
            val pill = TextView(this).apply {
                text = mode.shortLabel
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setBackgroundResource(R.drawable.key_special_bg)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                }
                setOnClickListener {
                    performHaptic()
                    prefs.voiceMode = mode
                    modeChipBtn?.text = mode.shortLabel
                    statusText?.text = mode.fullLabel
                    isModePickerOpen = false
                    modePickerBar?.visibility = View.GONE
                }
            }
            row.addView(pill)
        }
        scroll.addView(row)
        return scroll
    }

    private fun buildEmojiSearchStrip(): LinearLayout {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#1A1F29"))
            setPadding(dp(6), dp(4), dp(6), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val queryLabel = TextView(this).apply {
            text = "🔍 تایپ کنید (مثلاً: قلب، خنده، fire)..."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        emojiSearchDisplay = queryLabel
        topRow.addView(queryLabel)
        topRow.addView(createToolbarButton("✖️") {
            isEmojiSearching = false
            emojiSearchQuery = ""
            refreshUiMode()
        })
        wrapper.addView(topRow)

        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val resRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(2))
        }
        emojiSearchResultsRow = resRow
        scroll.addView(resRow)
        wrapper.addView(scroll)
        return wrapper
    }

    private fun updateEmojiSearchResults() {
        emojiSearchDisplay?.text = if (emojiSearchQuery.isBlank()) {
            "🔍 تایپ کنید (مثلاً: قلب، خنده، آتش، fire)..."
        } else {
            "🔍 جستجو: $emojiSearchQuery"
        }
        val row = emojiSearchResultsRow ?: return
        row.removeAllViews()
        val matches = EmojiData.search(emojiSearchQuery).take(24)
        for (item in matches) {
            val em = if (item.supportsSkinTone) prefs.getPreferredSkinTone(item.emoji) else item.emoji
            val tv = TextView(this).apply {
                text = em
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                setOnClickListener {
                    performHaptic()
                    currentInputConnection?.commitText(em, 1)
                    prefs.addRecentEmoji(em)
                }
            }
            row.addView(tv)
        }
    }

    private fun buildEmojiPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(ContextCompat.getColor(this@GeminiKeyboardService, R.color.kb_bg))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(235)
            )
        }

        // Top search trigger + close row (opens live IME-native emoji search above keys)
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(4))
        }
        val searchBox = TextView(this).apply {
            text = "🔍 جستجوی ایموجی (فارسی یا انگلیسی: قلب، خنده، fire...)"
            setTextColor(Color.parseColor("#A5B1C2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setSingleLine(true)
            setBackgroundColor(Color.parseColor("#1E222B"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                performHaptic()
                isEmojiOpen = false
                isEmojiSearching = true
                emojiSearchQuery = ""
                refreshUiMode()
            }
        }
        searchRow.addView(searchBox)
        searchRow.addView(createToolbarButton("⌫") { deleteBackward() })
        searchRow.addView(createToolbarButton("ABC") {
            isEmojiOpen = false
            refreshUiMode()
        })
        panel.addView(searchRow)

        // Skin tone selector bar (shown on long-press of tone-capable emojis)
        val toneBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#242A36"))
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        skinToneBar = toneBar
        panel.addView(toneBar)

        // Category tabs (including Recent)
        val catRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(ContextCompat.getColor(this@GeminiKeyboardService, R.color.kb_toolbar_bg))
            setPadding(dp(2), dp(3), dp(2), dp(3))
        }
        catRow.addView(createEmojiTab("🕒", "recent"))
        for (cat in EmojiData.categories) {
            catRow.addView(createEmojiTab(cat.icon, cat.id))
        }
        panel.addView(catRow)

        // Scrollable emoji grid
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val grid = GridLayout(this).apply {
            columnCount = 8
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        emojiGrid = grid
        scroll.addView(grid)
        panel.addView(scroll)

        return panel
    }

    private fun createEmojiTab(icon: String, catId: String): TextView {
        return TextView(this).apply {
            text = icon
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                performHaptic()
                activeEmojiCatId = catId
                emojiSearchQuery = ""
                skinToneBar?.visibility = View.GONE
                populateEmojiGrid()
            }
        }
    }

    private fun populateEmojiGrid() {
        val grid = emojiGrid ?: return
        grid.removeAllViews()

        val items: List<EmojiItem> = when {
            emojiSearchQuery.isNotBlank() -> EmojiData.search(emojiSearchQuery)
            activeEmojiCatId == "recent" -> {
                val recents = prefs.recentEmojis
                if (recents.isEmpty()) EmojiData.categories.first().items
                else recents.map { EmojiItem(it, "") }
            }
            else -> EmojiData.categories.firstOrNull { it.id == activeEmojiCatId }?.items ?: emptyList()
        }

        for (item in items) {
            val displayEmoji = if (item.supportsSkinTone) {
                prefs.getPreferredSkinTone(item.emoji)
            } else {
                item.emoji
            }

            val cell = TextView(this).apply {
                text = displayEmoji
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(6), dp(2), dp(6))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                setOnClickListener {
                    performHaptic()
                    currentInputConnection?.commitText(displayEmoji, 1)
                    prefs.addRecentEmoji(displayEmoji)
                    skinToneBar?.visibility = View.GONE
                }
                if (item.supportsSkinTone) {
                    setOnLongClickListener {
                        performHaptic()
                        showSkinTonePicker(item.emoji)
                        true
                    }
                }
            }
            grid.addView(cell)
        }
    }

    private fun showSkinTonePicker(baseEmoji: String) {
        val bar = skinToneBar ?: return
        bar.removeAllViews()
        for ((mod, _) in EmojiData.SKIN_TONES) {
            val variant = EmojiData.applySkinTone(baseEmoji, mod)
            val tv = TextView(this).apply {
                text = variant
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                setOnClickListener {
                    performHaptic()
                    prefs.setPreferredSkinTone(baseEmoji, variant)
                    prefs.addRecentEmoji(variant)
                    currentInputConnection?.commitText(variant, 1)
                    bar.visibility = View.GONE
                    populateEmojiGrid()
                }
            }
            bar.addView(tv)
        }
        bar.visibility = View.VISIBLE
    }

    private fun buildVoiceOnlyPanel(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(20), dp(16), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )

            val mic = TextView(this@GeminiKeyboardService).apply {
                text = "🎙️ لمس برای شروع تایپ صوتی با Gemini"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(24), dp(18), dp(24), dp(18))
                setBackgroundResource(R.drawable.key_accent_bg)
                setOnClickListener { toggleVoiceRecording() }
            }
            bigMicBtn = mic
            addView(mic)

            val actionsRow = LinearLayout(this@GeminiKeyboardService).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }

            actionsRow.addView(createSmallPill("بازگشت به کیبورد قبلی") { switchToPreviousKeyboard() })
            actionsRow.addView(createSmallPill("نمایش کیبورد کامل") {
                forceShowFullKeyboard = true
                refreshUiMode()
            })
            actionsRow.addView(createSmallPill("⌫ پاک کردن") { deleteBackward() })
            addView(actionsRow)
        }
    }

    private fun createSmallPill(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(ContextCompat.getColor(this@GeminiKeyboardService, R.color.kb_key_text))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundResource(R.drawable.key_special_bg)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            setOnClickListener {
                performHaptic()
                onClick()
            }
        }
    }

    private fun createToolbarButton(symbol: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = symbol
            setTextColor(ContextCompat.getColor(this@GeminiKeyboardService, R.color.kb_key_text))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(4), dp(7), dp(4))
            setOnClickListener {
                performHaptic()
                onClick()
            }
        }
    }

    private fun refreshUiMode() {
        modeChipBtn?.text = prefs.voiceMode.shortLabel
        emojiSearchBar?.visibility = if (isEmojiSearching) View.VISIBLE else View.GONE
        if (isEmojiSearching) updateEmojiSearchResults()
        val voiceOnly = prefs.voiceOnlyMode && !forceShowFullKeyboard && !isEmojiOpen && !isEmojiSearching
        when {
            voiceOnly -> {
                keysWrapper?.visibility = View.GONE
                emojiPanelContainer?.visibility = View.GONE
                voicePanelContainer?.visibility = View.VISIBLE
            }
            isEmojiOpen -> {
                keysWrapper?.visibility = View.GONE
                voicePanelContainer?.visibility = View.GONE
                emojiPanelContainer?.visibility = View.VISIBLE
                populateEmojiGrid()
            }
            else -> {
                voicePanelContainer?.visibility = View.GONE
                emojiPanelContainer?.visibility = View.GONE
                keysWrapper?.visibility = View.VISIBLE
                renderKeys()
            }
        }
        updateVoiceButtonsUi()
    }

    private fun renderKeys() {
        val container = keysContainer ?: return
        container.removeAllViews()
        keyHitBoxes.clear()

        val rows = KeyboardLayouts.rowsFor(currentMode)
        val trackedViews = ArrayList<Pair<String, View>>()

        for (row in rows) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(46)
                ).apply { bottomMargin = dp(5) }
            }

            for (spec in row) {
                val keyView = TextView(this).apply {
                    text = spec.label
                    setTextColor(ContextCompat.getColor(this@GeminiKeyboardService, R.color.kb_key_text))
                    setTextSize(
                        TypedValue.COMPLEX_UNIT_SP,
                        when (spec.type) {
                            KeyType.ZWNJ -> 10f
                            KeyType.SYMBOLS, KeyType.SPACE, KeyType.UNICODE_PAGE -> 12.5f
                            else -> 18f
                        }
                    )
                    gravity = Gravity.CENTER
                    setBackgroundResource(
                        if (spec.type == KeyType.CHAR || spec.type == KeyType.SPACE) {
                            R.drawable.key_bg
                        } else {
                            R.drawable.key_special_bg
                        }
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        spec.weight
                    ).apply {
                        marginStart = dp(2)
                        marginEnd = dp(2)
                    }
                }

                when (spec.type) {
                    KeyType.BACKSPACE -> {
                        keyView.setOnTouchListener { v, event ->
                            when (event.action) {
                                MotionEvent.ACTION_DOWN -> {
                                    v.isPressed = true
                                    performHaptic()
                                    deleteBackward()
                                    mainHandler.postDelayed(repeatDeleteRunnable, 380)
                                    true
                                }
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                    v.isPressed = false
                                    mainHandler.removeCallbacks(repeatDeleteRunnable)
                                    true
                                }
                                else -> false
                            }
                        }
                    }
                    KeyType.SPACE -> {
                        // Swipe left/right on Spacebar to glide cursor + show magnified preview strip!
                        keyView.setOnTouchListener { v, event ->
                            when (event.action) {
                                MotionEvent.ACTION_DOWN -> {
                                    v.isPressed = true
                                    spaceLastX = event.x
                                    spaceMoved = false
                                    isSpaceCursorActive = false
                                    true
                                }
                                MotionEvent.ACTION_MOVE -> {
                                    val dx = event.x - spaceLastX
                                    if (abs(dx) >= dp(14)) {
                                        isSpaceCursorActive = true
                                        spaceMoved = true
                                        val steps = (dx / dp(14)).toInt()
                                        if (steps != 0) {
                                            moveCursorBy(steps)
                                            spaceLastX = event.x
                                            showCursorZoomPreview()
                                        }
                                    }
                                    true
                                }
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                    v.isPressed = false
                                    cursorZoomBar?.visibility = View.GONE
                                    if (!spaceMoved && event.action == MotionEvent.ACTION_UP) {
                                        performHaptic()
                                        handleKeyClick(spec)
                                    }
                                    isSpaceCursorActive = false
                                    spaceMoved = false
                                    true
                                }
                                else -> false
                            }
                        }
                    }
                    else -> {
                        keyView.setOnClickListener {
                            performHaptic()
                            handleKeyClick(spec)
                        }
                        if (spec.type == KeyType.LANG) {
                            keyView.setOnLongClickListener {
                                switchKeyboard()
                                true
                            }
                        }
                    }
                }

                if (spec.type == KeyType.CHAR && spec.output.length == 1) {
                    trackedViews.add(spec.output to keyView)
                }

                rowLayout.addView(keyView)
            }
            container.addView(rowLayout)
        }

        // Capture key hit boxes after layout for gesture typing
        container.post {
            keyHitBoxes.clear()
            val wrapperLoc = IntArray(2)
            keysWrapper?.getLocationOnScreen(wrapperLoc) ?: return@post
            val loc = IntArray(2)
            for ((ch, v) in trackedViews) {
                v.getLocationOnScreen(loc)
                val left = (loc[0] - wrapperLoc[0]).toFloat()
                val top = (loc[1] - wrapperLoc[1]).toFloat()
                keyHitBoxes.add(KeyHitBox(ch, RectF(left, top, left + v.width, top + v.height)))
            }
        }
    }

    private fun findHitKey(x: Float, y: Float): KeyHitBox? {
        return keyHitBoxes.firstOrNull { it.rect.contains(x, y) }
    }

    private fun finishGestureSwipe() {
        val candidates = GestureTypingEngine.decode(
            path = gesturePath,
            keyBoxes = keyHitBoxes,
            isPersian = currentLanguagePersian,
            extraWords = prefs.getUserLearnedWords()
        )
        if (candidates.isEmpty()) return

        val topWord = candidates.first()
        currentInputConnection?.commitText("$topWord ", 1)
        performHaptic()
        showGestureSuggestions(candidates, topWord)
    }

    private fun showGestureSuggestions(candidates: List<String>, committedWord: String) {
        val bar = suggestionBar ?: return
        bar.removeAllViews()
        if (candidates.size <= 1) {
            bar.visibility = View.GONE
            return
        }
        bar.visibility = View.VISIBLE
        for (word in candidates) {
            val chip = TextView(this).apply {
                text = word
                setTextColor(if (word == committedWord) Color.parseColor("#8AB4F8") else Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    performHaptic()
                    if (word != committedWord) {
                        currentInputConnection?.deleteSurroundingText(committedWord.length + 1, 0)
                        currentInputConnection?.commitText("$word ", 1)
                    }
                    bar.visibility = View.GONE
                }
            }
            bar.addView(chip)
        }
    }

    private fun moveCursorBy(steps: Int) {
        val ic = currentInputConnection ?: return
        val keyCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        repeat(abs(steps)) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
        performHaptic()
    }

    private fun showCursorZoomPreview() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(16, 0)?.toString()?.replace("\n", "↵") ?: ""
        val after = ic.getTextAfterCursor(16, 0)?.toString()?.replace("\n", "↵") ?: ""
        cursorZoomBar?.text = "🔍  $before│$after"
        cursorZoomBar?.visibility = View.VISIBLE
    }

    private fun handleKeyClick(spec: KeySpec) {
        val ic = currentInputConnection ?: return
        suggestionBar?.visibility = View.GONE

        when (spec.type) {
            KeyType.CHAR -> {
                if (isEmojiSearching) {
                    emojiSearchQuery += spec.output
                    updateEmojiSearchResults()
                    return
                }
                ic.commitText(spec.output, 1)
                currentWordBuffer.append(spec.output)
                if (currentMode == KeyboardMode.ENGLISH_SHIFT) {
                    currentMode = KeyboardMode.ENGLISH
                    renderKeys()
                } else if (currentMode == KeyboardMode.PERSIAN_SHIFT) {
                    currentMode = KeyboardMode.PERSIAN
                    renderKeys()
                }
            }
            KeyType.SPACE -> {
                if (currentWordBuffer.length >= 2) {
                    prefs.learnWord(currentWordBuffer.toString())
                }
                currentWordBuffer.clear()
                ic.commitText(" ", 1)
            }
            KeyType.ZWNJ -> {
                ic.commitText("\u200C", 1)
            }
            KeyType.BACKSPACE -> deleteBackward()
            KeyType.SHIFT -> {
                currentMode = when (currentMode) {
                    KeyboardMode.PERSIAN -> KeyboardMode.PERSIAN_SHIFT
                    KeyboardMode.PERSIAN_SHIFT -> KeyboardMode.PERSIAN
                    KeyboardMode.ENGLISH -> KeyboardMode.ENGLISH_SHIFT
                    KeyboardMode.ENGLISH_SHIFT -> KeyboardMode.ENGLISH
                    KeyboardMode.SYMBOLS_1 -> KeyboardMode.SYMBOLS_2
                    KeyboardMode.SYMBOLS_2 -> KeyboardMode.SYMBOLS_1
                    KeyboardMode.UNICODE_SYMBOLS -> KeyboardMode.SYMBOLS_1
                }
                renderKeys()
            }
            KeyType.UNICODE_PAGE -> {
                currentMode = KeyboardMode.UNICODE_SYMBOLS
                renderKeys()
            }
            KeyType.SYMBOLS -> {
                currentMode = when (currentMode) {
                    KeyboardMode.SYMBOLS_1, KeyboardMode.SYMBOLS_2, KeyboardMode.UNICODE_SYMBOLS -> {
                        if (currentLanguagePersian) KeyboardMode.PERSIAN else KeyboardMode.ENGLISH
                    }
                    else -> KeyboardMode.SYMBOLS_1
                }
                renderKeys()
            }
            KeyType.LANG -> {
                currentLanguagePersian = !currentLanguagePersian
                currentMode = if (currentLanguagePersian) KeyboardMode.PERSIAN else KeyboardMode.ENGLISH
                renderKeys()
            }
            KeyType.ENTER -> {
                currentWordBuffer.clear()
                val editorInfo = currentInputEditorInfo
                val imeOpts = editorInfo?.imeOptions ?: 0
                val action = imeOpts and EditorInfo.IME_MASK_ACTION
                val inputType = editorInfo?.inputType ?: 0
                val isMultiLine = (inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0

                // In chats / multi-line fields, always insert newline (\n) instead of sending!
                if (prefs.enterAlwaysNewlineInChats && (isMultiLine || action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED)) {
                    ic.commitText("\n", 1)
                } else if (action == EditorInfo.IME_ACTION_SEARCH || action == EditorInfo.IME_ACTION_GO || action == EditorInfo.IME_ACTION_NEXT || action == EditorInfo.IME_ACTION_DONE) {
                    ic.performEditorAction(action)
                } else {
                    ic.commitText("\n", 1)
                }
            }
        }
    }

    private fun deleteBackward() {
        if (isEmojiSearching) {
            if (emojiSearchQuery.isNotEmpty()) {
                emojiSearchQuery = emojiSearchQuery.dropLast(1)
                updateEmojiSearchResults()
            }
            return
        }
        val ic = currentInputConnection ?: return
        if (currentWordBuffer.isNotEmpty()) {
            currentWordBuffer.deleteCharAt(currentWordBuffer.length - 1)
        }
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
    }

    private fun toggleVoiceRecording() {
        performHaptic()
        if (isProcessingVoice && !recorder.isRecording) return

        if (recorder.isRecording) {
            stopAndTranscribe()
            return
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            statusText?.text = "مجوز میکروفون نیاز است"
            openSettings()
            return
        }

        if (prefs.apiKey.isBlank()) {
            statusText?.text = "کلید API را در تنظیمات وارد کنید"
            openSettings()
            return
        }

        recordingSeconds = 0
        val activeMode = prefs.voiceMode
        val liveCallback: ((ByteArray) -> Unit)? = if (activeMode.isLiveStreaming) {
            { wavChunk -> sendLiveChunk(wavChunk) }
        } else {
            null
        }

        val started = recorder.start(
            scope = serviceScope,
            liveChunkCallback = liveCallback,
            onError = { err ->
                mainHandler.post {
                    statusText?.text = err
                    updateVoiceButtonsUi()
                }
            }
        )
        if (started) {
            statusText?.text = "🎙️ ${activeMode.shortLabel} 00:00"
            mainHandler.postDelayed(timerRunnable, 1000)
            updateVoiceButtonsUi()
        }
    }

    private fun sendLiveChunk(wavChunk: ByteArray) {
        serviceScope.launch {
            val result = GeminiApiClient.transcribeAudio(
                apiKey = prefs.apiKey,
                modelId = prefs.modelId,
                baseUrl = prefs.baseUrl,
                prompt = prefs.resolvePrompt(AiVoiceMode.LIVE),
                wavBytes = wavChunk
            )
            if (result is TranscriptionResult.Success && result.text.isNotBlank()) {
                liveCommitMutex.withLock {
                    currentInputConnection?.commitText(result.text.trim() + " ", 1)
                }
            }
        }
    }

    private fun cancelVoiceRecording() {
        mainHandler.removeCallbacks(timerRunnable)
        recorder.cancel()
        isProcessingVoice = false
        statusText?.text = "ضبط لغو شد"
        updateVoiceButtonsUi()
    }

    private fun stopAndTranscribe() {
        mainHandler.removeCallbacks(timerRunnable)
        val wavBytes = recorder.stopAndGetWav()
        val activeMode = prefs.voiceMode

        if (wavBytes.size <= 44) {
            statusText?.text = if (activeMode.isLiveStreaming) "✅ پایان تایپ زنده" else "صدایی ضبط نشد"
            updateVoiceButtonsUi()
            return
        }

        isProcessingVoice = true
        statusText?.text = "⏳ پردازش (${activeMode.shortLabel})..."
        updateVoiceButtonsUi()

        serviceScope.launch {
            val result = GeminiApiClient.transcribeAudio(
                apiKey = prefs.apiKey,
                modelId = prefs.modelId,
                baseUrl = prefs.baseUrl,
                prompt = prefs.resolvePrompt(activeMode),
                wavBytes = wavBytes
            )
            isProcessingVoice = false
            when (result) {
                is TranscriptionResult.Success -> {
                    liveCommitMutex.withLock {
                        currentInputConnection?.commitText(result.text + " ", 1)
                    }
                    statusText?.text = "✅ انجام شد"
                    if (prefs.autoSwitchBackAfterVoice) {
                        switchToPreviousKeyboard()
                    }
                }
                is TranscriptionResult.Error -> {
                    statusText?.text = "⚠️ ${result.message}"
                    Toast.makeText(this@GeminiKeyboardService, result.message, Toast.LENGTH_LONG).show()
                }
            }
            updateVoiceButtonsUi()
        }
    }

    private fun updateVoiceButtonsUi() {
        when {
            recorder.isRecording -> {
                micToolbarBtn?.text = "⏹️"
                micToolbarBtn?.setBackgroundColor(ContextCompat.getColor(this, R.color.kb_recording))
                bigMicBtn?.text = "⏹️ توقف و ارسال (${prefs.voiceMode.shortLabel})"
                bigMicBtn?.setBackgroundColor(ContextCompat.getColor(this, R.color.kb_recording))
                cancelVoiceBtn?.visibility = View.VISIBLE
            }
            isProcessingVoice -> {
                micToolbarBtn?.text = "⏳"
                micToolbarBtn?.setBackgroundColor(ContextCompat.getColor(this, R.color.kb_processing))
                bigMicBtn?.text = "⏳ در حال پردازش با Gemini..."
                bigMicBtn?.setBackgroundColor(ContextCompat.getColor(this, R.color.kb_processing))
                cancelVoiceBtn?.visibility = View.GONE
            }
            else -> {
                micToolbarBtn?.text = "🎙️"
                micToolbarBtn?.setBackgroundResource(R.drawable.key_accent_bg)
                bigMicBtn?.text = "🎙️ شروع تایپ صوتی (${prefs.voiceMode.shortLabel})"
                bigMicBtn?.setBackgroundResource(R.drawable.key_accent_bg)
                cancelVoiceBtn?.visibility = View.GONE
            }
        }
    }

    private fun switchKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showInputMethodPicker()
    }

    private fun switchToPreviousKeyboard() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (!switchToPreviousInputMethod()) switchKeyboard()
        } else {
            switchKeyboard()
        }
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    private fun openOcrActivity() {
        startActivity(Intent(this, OcrActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    private fun performHaptic() {
        if (!prefs.hapticFeedback) return
        val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(16, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(16)
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
}
