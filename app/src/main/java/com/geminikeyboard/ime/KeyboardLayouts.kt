package com.geminikeyboard.ime

enum class KeyboardMode {
    PERSIAN,
    PERSIAN_SHIFT,
    ENGLISH,
    ENGLISH_SHIFT,
    SYMBOLS_1,
    SYMBOLS_2,
    UNICODE_SYMBOLS
}

data class KeySpec(
    val label: String,
    val output: String = label,
    val weight: Float = 1f,
    val type: KeyType = KeyType.CHAR
)

enum class KeyType {
    CHAR,
    SHIFT,
    BACKSPACE,
    SYMBOLS,
    LANG,
    SPACE,
    ENTER,
    ZWNJ,
    UNICODE_PAGE
}

object KeyboardLayouts {

    private val persianRows: List<List<KeySpec>> = listOf(
        listOf("ض", "ص", "ث", "ق", "ف", "غ", "ع", "ه", "خ", "ح", "ج", "چ").map { KeySpec(it) },
        listOf("ش", "س", "ی", "ب", "ل", "ا", "ت", "ن", "م", "ک", "گ").map { KeySpec(it) },
        buildList {
            add(KeySpec("⇧", type = KeyType.SHIFT, weight = 1.4f))
            listOf("ظ", "ط", "ز", "ر", "ذ", "د", "پ", "و").forEach { add(KeySpec(it)) }
            add(KeySpec("⌫", type = KeyType.BACKSPACE, weight = 1.4f))
        },
        listOf(
            KeySpec("۱۲۳", type = KeyType.SYMBOLS, weight = 1.4f),
            KeySpec("🌐", type = KeyType.LANG, weight = 1.1f),
            KeySpec("نیم‌ف", output = "\u200C", type = KeyType.ZWNJ, weight = 1.0f),
            KeySpec("فاصله", output = " ", type = KeyType.SPACE, weight = 3.8f),
            KeySpec("،", output = "،", weight = 1.0f),
            KeySpec(".", output = ".", weight = 1.0f),
            KeySpec("↵", type = KeyType.ENTER, weight = 1.5f)
        )
    )

    private val persianShiftRows: List<List<KeySpec>> = listOf(
        listOf("آ", "أ", "إ", "ؤ", "ئ", "ء", "ة", "ي", "ك", "ژ", "«", "»").map { KeySpec(it) },
        listOf("َ", "ُ", "ِ", "ّ", "ً", "ٌ", "ٍ", "ْ", "ـ", "؛", "؟").map { KeySpec(it) },
        buildList {
            add(KeySpec("⇧", type = KeyType.SHIFT, weight = 1.4f))
            listOf("!", "@", "#", "(", ")", "-", "_", "/").forEach { add(KeySpec(it)) }
            add(KeySpec("⌫", type = KeyType.BACKSPACE, weight = 1.4f))
        },
        persianRows.last()
    )

    private val englishRows: List<List<KeySpec>> = listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p").map { KeySpec(it) },
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l").map { KeySpec(it) },
        buildList {
            add(KeySpec("⇧", type = KeyType.SHIFT, weight = 1.5f))
            listOf("z", "x", "c", "v", "b", "n", "m").forEach { add(KeySpec(it)) }
            add(KeySpec("⌫", type = KeyType.BACKSPACE, weight = 1.5f))
        },
        listOf(
            KeySpec("?123", type = KeyType.SYMBOLS, weight = 1.5f),
            KeySpec("🌐", type = KeyType.LANG, weight = 1.1f),
            KeySpec(",", output = ",", weight = 1.0f),
            KeySpec("Space", output = " ", type = KeyType.SPACE, weight = 4.2f),
            KeySpec(".", output = ".", weight = 1.0f),
            KeySpec("↵", type = KeyType.ENTER, weight = 1.5f)
        )
    )

    private val englishShiftRows: List<List<KeySpec>> = listOf(
        listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P").map { KeySpec(it) },
        listOf("A", "S", "D", "F", "G", "H", "J", "K", "L").map { KeySpec(it) },
        buildList {
            add(KeySpec("⇪", type = KeyType.SHIFT, weight = 1.5f))
            listOf("Z", "X", "C", "V", "B", "N", "M").forEach { add(KeySpec(it)) }
            add(KeySpec("⌫", type = KeyType.BACKSPACE, weight = 1.5f))
        },
        englishRows.last()
    )

    private val symbols1Rows: List<List<KeySpec>> = listOf(
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { KeySpec(it) },
        listOf("@", "#", "\$", "_", "&", "-", "+", "(", ")", "/").map { KeySpec(it) },
        buildList {
            add(KeySpec("=\\<", type = KeyType.SHIFT, weight = 1.4f))
            listOf("*", "\"", "'", ":", ";", "!", "?").forEach { add(KeySpec(it)) }
            add(KeySpec("♥★", type = KeyType.UNICODE_PAGE, weight = 1.2f))
            add(KeySpec("⌫", type = KeyType.BACKSPACE, weight = 1.4f))
        },
        listOf(
            KeySpec("ABC", type = KeyType.SYMBOLS, weight = 1.5f),
            KeySpec("🌐", type = KeyType.LANG, weight = 1.1f),
            KeySpec("،", output = "،", weight = 1.0f),
            KeySpec("Space", output = " ", type = KeyType.SPACE, weight = 4.2f),
            KeySpec(".", output = ".", weight = 1.0f),
            KeySpec("↵", type = KeyType.ENTER, weight = 1.5f)
        )
    )

    private val symbols2Rows: List<List<KeySpec>> = listOf(
        listOf("۱", "۲", "۳", "۴", "۵", "۶", "۷", "۸", "۹", "۰").map { KeySpec(it) },
        listOf("~", "`", "|", "•", "√", "π", "÷", "×", "{", "}").map { KeySpec(it) },
        buildList {
            add(KeySpec("123", type = KeyType.SHIFT, weight = 1.4f))
            listOf("=", "\\", "[", "]", "<", ">", "%").forEach { add(KeySpec(it)) }
            add(KeySpec("♥★", type = KeyType.UNICODE_PAGE, weight = 1.2f))
            add(KeySpec("⌫", type = KeyType.BACKSPACE, weight = 1.4f))
        },
        symbols1Rows.last()
    )

    // Dedicated Unicode text symbols & decorative characters (♥ ♡ ❤ ★ → ✓ etc.)
    private val unicodeSymbolsRows: List<List<KeySpec>> = listOf(
        listOf("♥", "♡", "❤", "❥", "★", "☆", "✦", "✧", "✿", "❀").map { KeySpec(it) },
        listOf("→", "←", "↑", "↓", "↔", "➔", "➤", "✓", "✔", "✘").map { KeySpec(it) },
        buildList {
            add(KeySpec("123", type = KeyType.SHIFT, weight = 1.4f))
            listOf("«", "»", "—", "…", "°", "±", "≈", "∞").forEach { add(KeySpec(it)) }
            add(KeySpec("⌫", type = KeyType.BACKSPACE, weight = 1.4f))
        },
        listOf(
            KeySpec("ABC", type = KeyType.SYMBOLS, weight = 1.4f),
            KeySpec("©", output = "©", weight = 0.9f),
            KeySpec("™", output = "™", weight = 0.9f),
            KeySpec("Space", output = " ", type = KeyType.SPACE, weight = 3.2f),
            KeySpec("€", output = "€", weight = 0.9f),
            KeySpec("﷼", output = "﷼", weight = 0.9f),
            KeySpec("↵", type = KeyType.ENTER, weight = 1.4f)
        )
    )

    fun rowsFor(mode: KeyboardMode): List<List<KeySpec>> = when (mode) {
        KeyboardMode.PERSIAN -> persianRows
        KeyboardMode.PERSIAN_SHIFT -> persianShiftRows
        KeyboardMode.ENGLISH -> englishRows
        KeyboardMode.ENGLISH_SHIFT -> englishShiftRows
        KeyboardMode.SYMBOLS_1 -> symbols1Rows
        KeyboardMode.SYMBOLS_2 -> symbols2Rows
        KeyboardMode.UNICODE_SYMBOLS -> unicodeSymbolsRows
    }
}
