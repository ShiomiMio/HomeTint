// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.format

/**
 * A library's ratings summed up in Steam's review-summary words, the same in the app and on the community's web pages:
 * the share of ratings recommending it picks the level along Steam's lines (80 / 70 / 40 / 20 %), and the count picks
 * how strong the two outer words are (Steam's 50 and 500). None under [MIN] ratings (Steam: 10; fewer here, a small
 * community). [key] names its text in the string files.
 */
enum class RatingLevel(val key: String) {
    /** At least 95 % recommend it, of at least [MOST]. */
    OVERWHELMINGLY_POSITIVE("rating_level_overwhelmingly_positive"),
    /** At least 80 %, of at least [MANY]. */
    VERY_POSITIVE("rating_level_very_positive"),
    /** At least 80 %, of fewer. */
    POSITIVE("rating_level_positive"),
    /** At least 70 %. */
    MOSTLY_POSITIVE("rating_level_mostly_positive"),
    /** At least 40 %. */
    MIXED("rating_level_mixed"),
    /** At least 20 %. */
    MOSTLY_NEGATIVE("rating_level_mostly_negative"),
    /** Under 20 %, of fewer than [MANY]. */
    NEGATIVE("rating_level_negative"),
    /** Under 20 %, of at least [MANY]. */
    VERY_NEGATIVE("rating_level_very_negative"),
    /** Under 20 %, of at least [MOST]. */
    OVERWHELMINGLY_NEGATIVE("rating_level_overwhelmingly_negative");

    /** One of the four recommending levels (Steam shows them in one colour, the four others in another). */
    val positive: Boolean get() = ordinal < MIXED.ordinal

    /** One of the four not recommending levels. */
    val negative: Boolean get() = ordinal > MIXED.ordinal

    companion object {
        private const val MIN = 5
        private const val MANY = 50
        private const val MOST = 500

        /** The level for [up] ratings recommending a library and [down] not; null when there are too few. */
        fun of(up: Int, down: Int): RatingLevel? {
            if (up < 0 || down < 0) return null
            val n = up.toLong() + down
            if (n < MIN) return null
            // (Whole numbers: 100·up against the share of n, so no rounding moves a library across a line.)
            val pct = up * 100L
            return when {
                pct >= 95 * n && n >= MOST -> OVERWHELMINGLY_POSITIVE
                pct >= 80 * n -> if (n >= MANY) VERY_POSITIVE else POSITIVE
                pct >= 70 * n -> MOSTLY_POSITIVE
                pct >= 40 * n -> MIXED
                pct >= 20 * n -> MOSTLY_NEGATIVE
                n >= MOST -> OVERWHELMINGLY_NEGATIVE
                n >= MANY -> VERY_NEGATIVE
                else -> NEGATIVE
            }
        }
    }
}
