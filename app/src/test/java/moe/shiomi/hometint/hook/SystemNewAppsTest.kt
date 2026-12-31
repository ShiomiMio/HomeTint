// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import android.app.usage.UsageStatsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** HyperOS: a new app is told of at once, one after the other at growing intervals, few enough for the jobs HomeTint is allowed. */
class SystemNewAppsTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val used = UsageStatsManager.STANDBY_BUCKET_ACTIVE
    private val today = UsageStatsManager.STANDBY_BUCKET_WORKING_SET
    private val frequent = UsageStatsManager.STANDBY_BUCKET_FREQUENT
    private val rare = UsageStatsManager.STANDBY_BUCKET_RARE

    /** When HomeTint is told, in minutes, with an app installed every [every] minutes for [hours] hours. */
    private fun told(bucket: Int, hours: Int, every: Int = 1): List<Long> {
        val pace = SystemNewApps.Pace()
        val start = 5 * hour
        val out = ArrayList<Long>()
        for (m in 0 until hours * 60L step every.toLong()) {
            val now = start + m * minute
            if (pace.left(now, bucket) > 0) continue
            pace.told(now, bucket)
            out += m
        }
        return out
    }

    @Test
    fun oneAppAtOnceMoreAtGrowingIntervals() {
        assertEquals(listOf(0L, 1, 3, 7, 15, 31, 61, 91), told(used, 2))
        assertEquals(listOf(0L, 10, 30, 70, 150, 310), told(frequent, 8))
        assertEquals(listOf(0L, 24 * 60), told(rare, 48))
        assertEquals(listOf(0L, 24 * 60), told(UsageStatsManager.STANDBY_BUCKET_RESTRICTED, 48))
        // (With minutes between them each is told of at once, until there are many.)
        assertEquals(listOf(0L, 5, 10, 15, 25, 45), told(used, 1, every = 5))
    }

    /** The jobs of HyperOS 4's quota: some are left for dark mode and the colours, however many apps come. */
    @Test
    fun jobsAreLeft() {
        for ((bucket, window, jobs) in listOf(Triple(today, 2, 10), Triple(frequent, 8, 8), Triple(rare, 24, 3))) {
            val all = told(bucket, 5 * window)
            for (t in all) assertTrue("$bucket: $all", all.count { it in t until t + window * 60 } <= jobs - 2)
        }
    }

    @Test
    fun afterAQuietWhileItStartsOver() {
        val pace = SystemNewApps.Pace()
        assertEquals(0L, pace.left(0, used))
        for (m in listOf(10L, 11, 13)) pace.told(m * minute, used)
        assertEquals(4 * minute, pace.left(13 * minute, used))
        assertEquals(0L, pace.left(17 * minute, used))
        pace.told(3 * hour, used)
        assertEquals(minute, pace.left(3 * hour, used))
    }

    /** The bucket is the one HomeTint is in then: opened since, a day's pause is a short one; not opened, a short one is no less. */
    @Test
    fun theBucketOfNow() {
        val pace = SystemNewApps.Pace()
        pace.told(hour, rare)
        assertEquals(24 * hour, pace.left(hour, rare))
        assertEquals(0L, pace.left(hour + 30 * minute, used))
        pace.told(2 * hour, used)
        assertEquals(30 * minute, pace.left(2 * hour, used))
        pace.told(3 * hour, rare)
        assertEquals(24 * hour, pace.left(3 * hour, rare))
    }
}
