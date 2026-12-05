package com.xnotes.platform

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/** How a card was remembered, from the four buttons under it. */
enum class FlashcardGrade(val wire: String) {
    AGAIN("again"),
    HARD("hard"),
    GOOD("good"),
    EASY("easy"),
}

/**
 * A question and its answer, tied to the note it came from, with the SM-2 variables that decide
 * when it comes back: [easiness] is the multiplier, [intervalDays] the last gap, [repetitions] how
 * many times it has been answered right in a row, and [due] the epoch millisecond it is next due.
 *
 * [answer] is the text of a selected text box and [image] the file name of a selected ink crop
 * under `filesDir/flashcards/`; a card made from ink has one, a card made from text the other, and
 * a mixed selection may have both.
 */
data class Flashcard(
    val id: String,
    val question: String,
    val answer: String,
    val image: String?,
    val noteTitle: String?,
    val created: Long,
    val easiness: Double,
    val intervalDays: Int,
    val repetitions: Int,
    val due: Long,
) {
    fun isDue(now: Long = System.currentTimeMillis()): Boolean = due <= now
}

/** What the selection hands to the new-card dialog before the user names the question. */
data class FlashcardSeed(
    val answerText: String?,
    val answerImage: ByteArray?,
    val noteTitle: String? = null,
)

/**
 * The flashcard deck, kept beside the app's other config as `filesDir/config/flashcards.json`:
 * no account, no database, the same file-based persistence as the rest of the app.
 *
 * Scheduling follows SM-2. The four grades map onto its quality scale, with the small adaptations
 * a daily deck needs:
      *  - **Again** is a lapse: repetitions reset, the card returns in ten minutes (so it can be
     *    seen again shortly, or in the next study block), and easiness drops by 0.2.
 *  - **Hard** adds a repetition and grows the interval by 1.2x, never below a day, and easiness
 *    drops by 0.15.
 *  - **Good** is the textbook answer: 1 day, then 6, then the previous interval times easiness.
 *  - **Easy** starts at 3 and 8 days, then grows by the interval, the easiness and an extra 1.3x;
 *    easiness rises by 0.15.
 *
 * Easiness stays within 1.3..2.8, the range SM-2 keeps a card's growth in.
 */
class FlashcardStore(
    private val store: JsonStore,
    private val context: Context? = null,
) {

    val cards = mutableStateListOf<Flashcard>()

    init {
        load()
    }

    /** Cards due now, soonest first: the review session's queue. */
    fun due(now: Long = System.currentTimeMillis()): List<Flashcard> =
        cards.filter { it.due <= now }.sortedBy { it.due }

    fun dueCount(now: Long = System.currentTimeMillis()): Int = cards.count { it.due <= now }

    /**
     * Add a card and return it, or null when there is nothing to ask or nothing to answer with.
     * [answerImage] is PNG bytes (the selection already rendered and encoded off the main thread);
     * they are written under `filesDir/flashcards/`.
     */
    fun add(
        question: String,
        answer: String,
        answerImage: ByteArray?,
        noteTitle: String?,
        now: Long = System.currentTimeMillis(),
    ): Flashcard? {
        val asked = question.trim()
        val said = answer.trim()
        if (asked.isEmpty()) return null
        if (said.isEmpty() && answerImage == null) return null
        val id = UUID.randomUUID().toString()
        val imageName = answerImage?.let { writeImage(id, it) }
        // The image could not be written and there are no words to fall back on.
        if (said.isEmpty() && imageName == null) return null
        val card = Flashcard(
            id = id,
            question = asked,
            answer = said,
            image = imageName,
            noteTitle = noteTitle?.takeIf { it.isNotBlank() },
            created = now,
            easiness = START_EASINESS,
            intervalDays = 0,
            repetitions = 0,
            due = now,
        )
        cards.add(0, card)
        save()
        return card
    }

    /** Grade [card] and put the rescheduled copy back in the deck. */
    fun review(
        card: Flashcard,
        grade: FlashcardGrade,
        now: Long = System.currentTimeMillis(),
    ): Flashcard {
        val next = schedule(card, grade, now)
        val at = cards.indexOfFirst { it.id == card.id }
        if (at >= 0) cards[at] = next
        save()
        return next
    }

    fun delete(id: String) {
        val at = cards.indexOfFirst { it.id == id }
        if (at < 0) return
        val gone = cards.removeAt(at)
        gone.image?.let { imageDir()?.let { dir -> File(dir, it).delete() } }
        save()
    }

    /** The PNG of [card]'s answer image, or null when it has none (or the file is gone). */
    fun imageFile(card: Flashcard): File? =
        card.image?.let { name -> imageDir()?.let { dir -> File(dir, name).takeIf { it.isFile } } }

    // --- scheduling ---

    private fun schedule(card: Flashcard, grade: FlashcardGrade, now: Long): Flashcard {
        var easiness = card.easiness
        var repetitions = card.repetitions
        var interval = card.intervalDays
        val due: Long
        when (grade) {
            FlashcardGrade.AGAIN -> {
                repetitions = 0
                interval = 0
                easiness = (easiness - 0.2).coerceAtLeast(MIN_EASINESS)
                due = now + RELEARN_MS
            }
            FlashcardGrade.HARD -> {
                repetitions += 1
                interval = if (repetitions <= 1) 1 else max(1, (interval * 1.2).roundToInt())
                easiness = (easiness - 0.15).coerceAtLeast(MIN_EASINESS)
                due = now + days(interval)
            }
            FlashcardGrade.GOOD -> {
                repetitions += 1
                interval = when (repetitions) {
                    1 -> 1
                    2 -> 6
                    else -> max(1, (interval * easiness).roundToInt())
                }
                due = now + days(interval)
            }
            FlashcardGrade.EASY -> {
                repetitions += 1
                interval = when (repetitions) {
                    1 -> 3
                    2 -> 8
                    else -> max(1, (interval * easiness * 1.3).roundToInt())
                }
                easiness = (easiness + 0.15).coerceAtMost(MAX_EASINESS)
                due = now + days(interval)
            }
        }
        return card.copy(
            easiness = easiness,
            intervalDays = interval,
            repetitions = repetitions,
            due = due,
        )
    }

    private fun days(n: Int): Long = n.coerceAtLeast(1) * DAY_MS

    private fun writeImage(id: String, png: ByteArray): String? {
        val dir = imageDir() ?: return null
        val name = "$id.png"
        return runCatching {
            dir.mkdirs()
            File(dir, name).writeBytes(png)
            name
        }.getOrNull()
    }

    private fun imageDir(): File? = context?.let { File(it.filesDir, IMAGE_DIR) }

    // --- persistence ---

    private fun load() {
        val array = store.read().optJSONArray(KEY_CARDS) ?: return
        for (i in 0 until array.length()) {
            val json = array.optJSONObject(i) ?: continue
            val question = json.optString("q", "").takeIf { it.isNotBlank() } ?: continue
            val answer = json.optString("a", "")
            val image = json.optString("image", "").takeIf { it.isNotBlank() }
            if (answer.isBlank() && image == null) continue
            cards.add(
                Flashcard(
                    id = json.optString("id", "").ifBlank { UUID.randomUUID().toString() },
                    question = question,
                    answer = answer,
                    image = image,
                    noteTitle = json.optString("note", "").takeIf { it.isNotBlank() },
                    created = json.optLong("created", 0L),
                    easiness = json.optDouble("ef", START_EASINESS).coerceIn(MIN_EASINESS, MAX_EASINESS),
                    intervalDays = json.optInt("iv", 0).coerceAtLeast(0),
                    repetitions = json.optInt("reps", 0).coerceAtLeast(0),
                    due = json.optLong("due", 0L),
                ),
            )
        }
    }

    private fun save() {
        val array = JSONArray()
        for (card in cards) {
            array.put(
                JSONObject()
                    .put("id", card.id)
                    .put("q", card.question)
                    .put("a", card.answer)
                    .put("image", card.image ?: "")
                    .put("note", card.noteTitle ?: "")
                    .put("created", card.created)
                    .put("ef", card.easiness)
                    .put("iv", card.intervalDays)
                    .put("reps", card.repetitions)
                    .put("due", card.due),
            )
        }
        store.write(JSONObject().put("format", FORMAT).put(KEY_CARDS, array))
    }

    companion object {
        private const val FORMAT = 1
        private const val KEY_CARDS = "cards"
        private const val IMAGE_DIR = "flashcards"
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val RELEARN_MS = 10 * 60 * 1000L
        private const val START_EASINESS = 2.5
        private const val MIN_EASINESS = 1.3
        private const val MAX_EASINESS = 2.8

        /**
         * How many cards are due, read straight from the JSON without loading a deck. The daily
         * reminder runs in a broadcast receiver, where constructing Compose state would be waste.
         */
        fun dueCount(store: JsonStore, now: Long = System.currentTimeMillis()): Int {
            val array = store.read().optJSONArray(KEY_CARDS) ?: return 0
            var count = 0
            for (i in 0 until array.length()) {
                val json = array.optJSONObject(i) ?: continue
                if (json.optLong("due", 0L) <= now) count++
            }
            return count
        }
    }
}
