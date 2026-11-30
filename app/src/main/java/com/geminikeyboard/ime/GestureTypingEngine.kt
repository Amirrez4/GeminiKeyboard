package com.geminikeyboard.ime

import android.graphics.PointF
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.hypot

data class KeyHitBox(
    val char: String,
    val rect: RectF
) {
    val cx: Float get() = rect.centerX()
    val cy: Float get() = rect.centerY()
}

/**
 * Lightweight geometric swipe-typing decoder supporting Persian and English
 * plus user-learned words.
 */
object GestureTypingEngine {

    private val persianDict: List<String> = listOf(
        "سلام", "خوبی", "چطوری", "ممنون", "مرسی", "تشکر", "خواهش", "بله", "خیر", "نه", "آره",
        "اوکی", "باشه", "حتما", "لطفا", "ببخشید", "معذرت", "خداحافظ", "فعلا", "شب", "صبح", "ظهر", "عصر",
        "بخیر", "امروز", "فردا", "دیروز", "الان", "بعدا", "زود", "دیر", "همیشه", "هرگز", "گاهی",
        "من", "تو", "او", "ما", "شما", "آنها", "این", "آن", "اینجا", "آنجا", "کجا", "کی", "چرا", "چطور", "چند", "چی",
        "هست", "هستم", "هستی", "هستیم", "نیست", "بود", "بودم", "شد", "شده", "میشه", "نمیشه", "باید", "نباید",
        "میخوام", "میخوای", "میخواد", "میخوایم", "میتونم", "میتونی", "نمیتونم", "دارم", "داری", "داره", "داریم", "ندارم",
        "رفتم", "رفت", "میام", "بیا", "برو", "بگو", "گفت", "گفتم", "ببین", "دیدم", "میدونم", "نمیدونم",
        "فکر", "کار", "زمان", "وقت", "روز", "هفته", "ماه", "سال", "ساعت", "دقیقه", "لحظه",
        "خوب", "بد", "عالی", "فوق", "العاده", "زیبا", "قشنگ", "بزرگ", "کوچک", "جدید", "قدیمی", "سریع", "آسان", "سخت", "مهم",
        "پیام", "متن", "عکس", "تصویر", "فیلم", "ویدیو", "صدا", "صوتی", "کیبورد", "گوشی", "موبایل", "لپتاپ", "کامپیوتر",
        "اینترنت", "برنامه", "نرم", "افزار", "فایل", "لینک", "ارسال", "دریافت", "دانلود", "نصب", "تنظیمات",
        "هوش", "مصنوعی", "جمینای", "گوگل", "تلگرام", "واتساپ", "اینستاگرام", "ایمیل", "پروژه", "کد", "سایت",
        "دوست", "رفیق", "خانواده", "خانه", "دانشگاه", "کلاس", "درس", "امتحان", "استاد", "شرکت", "جلسه", "قرار",
        "پول", "قیمت", "خرید", "فروش", "سفارش", "آدرس", "شماره", "تلفن", "تماس", "زنگ", "جواب", "سوال",
        "خیلی", "کمی", "زیاد", "فقط", "همه", "هیچ", "دیگه", "هنوز", "ولی", "اما", "اگر", "چون", "برای", "درباره",
        "با", "به", "از", "در", "روی", "توی", "پیش", "کنار", "بعد", "قبل", "تا", "یا", "که", "را", "هم"
    )

    private val englishDict: List<String> = listOf(
        "hello", "hi", "hey", "thanks", "thank", "please", "sorry", "yes", "no", "ok", "okay", "sure", "great", "good",
        "morning", "afternoon", "evening", "night", "today", "tomorrow", "yesterday", "now", "later", "soon", "always",
        "the", "and", "for", "that", "this", "with", "from", "have", "are", "was", "were", "will", "would", "could", "should",
        "can", "cannot", "want", "need", "like", "love", "know", "think", "make", "take", "give", "come", "going", "done",
        "what", "when", "where", "why", "how", "who", "which", "about", "after", "before", "because", "between", "under",
        "message", "text", "voice", "audio", "photo", "image", "camera", "keyboard", "phone", "laptop", "computer", "screen",
        "google", "gemini", "studio", "model", "prompt", "email", "letter", "formal", "emoji", "telegram", "github", "build",
        "project", "code", "file", "link", "send", "check", "update", "version", "install", "download", "upload", "settings",
        "work", "time", "day", "week", "month", "year", "meeting", "call", "friend", "family", "home", "office", "university",
        "very", "really", "just", "only", "also", "still", "already", "never", "maybe", "probably", "actually", "perfect",
        "awesome", "nice", "cool", "best", "better", "fast", "quick", "easy", "hard", "important", "help", "please", "welcome"
    )

    fun decode(
        path: List<PointF>,
        keyBoxes: List<KeyHitBox>,
        isPersian: Boolean,
        extraWords: Set<String> = emptySet()
    ): List<String> {
        if (path.size < 3 || keyBoxes.isEmpty()) return emptyList()

        val keyMap = keyBoxes.associateBy { it.char.lowercase() }
        val startKey = nearestKey(path.first(), keyBoxes)?.char?.lowercase() ?: return emptyList()
        val endKey = nearestKey(path.last(), keyBoxes)?.char?.lowercase() ?: return emptyList()

        // Collapse path into ordered sequence of visited keys
        val visitedSeq = ArrayList<String>()
        for (pt in path) {
            val k = nearestKey(pt, keyBoxes)?.char?.lowercase() ?: continue
            if (visitedSeq.isEmpty() || visitedSeq.last() != k) {
                visitedSeq.add(k)
            }
        }
        if (visitedSeq.size < 2) return emptyList()

        val sampledPath = resample(path, 24)
        val baseDict = if (isPersian) persianDict else englishDict
        val candidates = (baseDict + extraWords).distinct()

        val scored = ArrayList<Pair<String, Float>>()
        for (word in candidates) {
            val w = word.lowercase()
            if (w.length < 2) continue

            val firstChar = w.first().toString()
            val lastChar = w.last().toString()
            val firstBox = keyMap[firstChar] ?: continue
            val lastBox = keyMap[lastChar] ?: continue

            val startDist = hypot(path.first().x - firstBox.cx, path.first().y - firstBox.cy)
            val endDist = hypot(path.last().x - lastBox.cx, path.last().y - lastBox.cy)
            val maxEndpointAllowance = firstBox.rect.width() * 1.65f
            if (startDist > maxEndpointAllowance || endDist > maxEndpointAllowance) continue

            // Build ideal polyline from word characters
            val wordPts = ArrayList<PointF>(w.length)
            var allFound = true
            for (ch in w) {
                val b = keyMap[ch.toString()]
                if (b == null) {
                    allFound = false
                    break
                }
                wordPts.add(PointF(b.cx, b.cy))
            }
            if (!allFound) continue

            val idealSampled = resample(wordPts, 24)
            var geomCost = 0f
            for (i in sampledPath.indices) {
                geomCost += hypot(sampledPath[i].x - idealSampled[i].x, sampledPath[i].y - idealSampled[i].y)
            }
            geomCost /= sampledPath.size

            // Subsequence bonus
            val subseqRatio = orderedMatchRatio(w, visitedSeq)
            val endpointBonus = (if (firstChar == startKey) -18f else 0f) + (if (lastChar == endKey) -18f else 0f)
            val totalScore = geomCost + endpointBonus - (subseqRatio * 35f) + abs(w.length - visitedSeq.size) * 3f
            scored.add(word to totalScore)
        }

        val results = scored.sortedBy { it.second }.take(3).map { it.first }
        if (results.isNotEmpty()) return results

        // Fallback: return collapsed sequence if short
        val fallback = visitedSeq.joinToString("")
        return if (fallback.length in 2..12) listOf(fallback) else emptyList()
    }

    private fun nearestKey(pt: PointF, boxes: List<KeyHitBox>): KeyHitBox? {
        var best: KeyHitBox? = null
        var bestDist = Float.MAX_VALUE
        for (box in boxes) {
            if (box.rect.contains(pt.x, pt.y)) return box
            val d = hypot(pt.x - box.cx, pt.y - box.cy)
            if (d < bestDist) {
                bestDist = d
                best = box
            }
        }
        return best
    }

    private fun orderedMatchRatio(word: String, seq: List<String>): Float {
        var idx = 0
        var matched = 0
        for (ch in word) {
            val s = ch.toString()
            var found = -1
            for (j in idx until seq.size) {
                if (seq[j] == s) {
                    found = j
                    break
                }
            }
            if (found >= 0) {
                matched++
                idx = found
            }
        }
        return matched.toFloat() / word.length.coerceAtLeast(1)
    }

    private fun resample(pts: List<PointF>, n: Int): List<PointF> {
        if (pts.size <= 1) return List(n) { pts.firstOrNull() ?: PointF(0f, 0f) }
        var totalLen = 0f
        for (i in 1 until pts.size) {
            totalLen += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        }
        if (totalLen < 1f) return List(n) { pts.first() }

        val step = totalLen / (n - 1)
        val out = ArrayList<PointF>(n)
        out.add(PointF(pts.first().x, pts.first().y))
        var acc = 0f
        var i = 1
        var prev = pts[0]
        while (i < pts.size && out.size < n) {
            val curr = pts[i]
            val d = hypot(curr.x - prev.x, curr.y - prev.y)
            if (acc + d >= step && d > 0f) {
                val t = (step - acc) / d
                val nx = prev.x + t * (curr.x - prev.x)
                val ny = prev.y + t * (curr.y - prev.y)
                val np = PointF(nx, ny)
                out.add(np)
                prev = np
                acc = 0f
            } else {
                acc += d
                prev = curr
                i++
            }
        }
        while (out.size < n) out.add(PointF(pts.last().x, pts.last().y))
        return out
    }
}
