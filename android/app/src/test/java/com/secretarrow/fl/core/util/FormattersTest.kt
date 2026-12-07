package com.secretarrow.fl.core.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * All expected strings were verified against BigDecimal semantics with python3
 * (scripts/verify_flop_formatting.py at the repo root sandbox).
 *
 * planck context: 1 FLOP = 10^18 planck, so amounts carried from the core arrive
 * with up to 18 decimals, e.g. "1.234567890123456782".
 */
class FormattersTest {
    // ------------------------------------------------------------------
    // formatFlop
    // ------------------------------------------------------------------

    @Test
    fun `formatFlop groups integers and trims trailing fraction zeros`() {
        assertEquals("1,234.5", Formatters.formatFlop("1234.500"))
    }

    @Test
    fun `formatFlop keeps a plain zero as zero`() {
        assertEquals("0", Formatters.formatFlop("0"))
    }

    @Test
    fun `formatFlop degrades malformed or blank input to zero`() {
        assertEquals("0", Formatters.formatFlop("not-a-number"))
        assertEquals("0", Formatters.formatFlop(""))
        assertEquals("0", Formatters.formatFlop("   "))
    }

    @Test
    fun `formatFlop trims surrounding whitespace before parsing`() {
        assertEquals("1,234.5", Formatters.formatFlop(" 1234.50 "))
    }

    @Test
    fun `formatFlop does not touch trailing zeros of the integer part`() {
        assertEquals("1,000", Formatters.formatFlop("1000"))
    }

    @Test
    fun `formatFlop groups a large amount with decimals`() {
        assertEquals("1,234,567.89", Formatters.formatFlop("1234567.890000"))
    }

    @Test
    fun `formatFlop keeps the sign outside the grouping`() {
        assertEquals("-9,876,543.21", Formatters.formatFlop("-9876543.21"))
    }

    @Test
    fun `formatFlop strips only trailing fraction zeros`() {
        assertEquals("0.5", Formatters.formatFlop("0.500"))
    }

    @Test
    fun `formatFlop renders the whole 18-decimal planck precision`() {
        // 1234567890123456782 planck = 1.234567890123456782 FLOP
        assertEquals("1.234567890123456782", Formatters.formatFlop("1.234567890123456782"))
    }

    @Test
    fun `formatFlop drops an 18th-decimal trailing zero`() {
        // 12345678901234567890 planck = 12.34567890123456789 FLOP
        assertEquals("12.34567890123456789", Formatters.formatFlop("12.345678901234567890"))
    }

    @Test
    fun `formatFlop groups raw integer planck-denominated strings`() {
        assertEquals("1,500,000,000,000,000,000", Formatters.formatFlop("1500000000000000000"))
    }

    @Test
    fun `formatFlop renders faucet-denominated amounts converted from planck`() {
        // python3-verified planck -> FLOP conversions (1 FLOP = 10^18 planck):
        assertEquals("1", Formatters.formatFlop("1")) // 1e18 planck
        assertEquals("0.5", Formatters.formatFlop("0.5")) // 5e17 planck (minimum refill spend)
        assertEquals("10", Formatters.formatFlop("10")) // 1e19 planck (grant / 24h cap)
        assertEquals("2.5", Formatters.formatFlop("2.5")) // 2.5e18 planck
    }

    @Test
    fun `formatFlop groups a head-block style integer`() {
        assertEquals("980,903", Formatters.formatFlop("980903"))
    }

    // ------------------------------------------------------------------
    // formatCountdown
    // ------------------------------------------------------------------

    @Test
    fun `formatCountdown never shows negative time`() {
        assertEquals("0s", Formatters.formatCountdown(0L))
        assertEquals("0s", Formatters.formatCountdown(-5_000L))
    }

    @Test
    fun `formatCountdown renders sub-minute time as seconds`() {
        assertEquals("30s", Formatters.formatCountdown(30_000L))
        assertEquals("59s", Formatters.formatCountdown(59_999L)) // floors, no rounding up
    }

    @Test
    fun `formatCountdown renders minutes and seconds`() {
        assertEquals("5m 30s", Formatters.formatCountdown(330_000L))
        assertEquals("20m 0s", Formatters.formatCountdown(1_200_000L))
    }

    @Test
    fun `formatCountdown renders hours and minutes`() {
        assertEquals("6h 12m", Formatters.formatCountdown(22_320_000L))
    }

    @Test
    fun `formatCountdown renders days and hours once a day is left`() {
        assertEquals("82d 4h", Formatters.formatCountdown(7_099_200_000L))
        assertEquals("1d 0h", Formatters.formatCountdown(86_400_000L))
    }

    // ------------------------------------------------------------------
    // snapshot countdown math
    // ------------------------------------------------------------------

    @Test
    fun `snapshot target is midnight UTC on 28 Feb 2027`() {
        // python3: datetime(2027, 2, 28, tzinfo=utc).timestamp() * 1000
        assertEquals(1_803_772_800_000L, Formatters.snapshotTargetEpochMs)
    }

    @Test
    fun `daysUntil is zero for the past and the present`() {
        assertEquals(0L, Formatters.daysUntil(Formatters.epochOfNow() - 1))
        assertEquals(0L, Formatters.daysUntil(Formatters.epochOfNow()))
    }

    @Test
    fun `daysUntil floors whole days and never rounds up`() {
        val now = Formatters.epochOfNow()
        // 5.5 days ahead: floor(5.5) = 5 regardless of when in the day this test runs.
        assertEquals(5L, Formatters.daysUntil(now + 5L * DAY_MS + DAY_MS / 2))
    }

    @Test
    fun `daysUntil is never negative even just past the target`() {
        // The clamp keeps the countdown at zero once the snapshot date has
        // passed; any instant before "now" must floor to 0, never negative.
        assertEquals(0L, Formatters.daysUntil(0L))
        assertEquals(0L, Formatters.daysUntil(Formatters.epochOfNow() - 1))
    }

    // ------------------------------------------------------------------
    // shortenAddress
    // ------------------------------------------------------------------

    @Test
    fun `shortenAddress keeps short addresses intact`() {
        assertEquals("5GrwmaFNkTzQ2", Formatters.shortenAddress("5GrwmaFNkTzQ2"))
    }

    @Test
    fun `shortenAddress keeps six characters on each side`() {
        assertEquals("5Grwma…CdEfGh", Formatters.shortenAddress("5GrwmaFNkTzQ2AbCdEfGh"))
    }

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}
