package il.ac.huji.buzzer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleDataTest {
    @Test
    fun onlyTheBuiltInSampleNameIsSample() {
        assertTrue(SampleData.isSampleSession("sample"))
        assertFalse(SampleData.isSampleSession("20261201_P01_S01"))
        assertFalse(SampleData.isSampleSession("videotest_20261201_120000"))
        assertFalse(SampleData.isSampleSession("sample_session"))
        assertFalse(SampleData.isSampleSession(""))
    }

    @Test
    fun aRealSessionIsNeverMarkedAsSample() {
        assertTrue(SampleData.showBadge("sample", detailsAreSample = true))
        // The flag alone is not enough: a recording must keep its own name.
        assertFalse(SampleData.showBadge("20261201_P01_S01", detailsAreSample = true))
        assertFalse(SampleData.showBadge("sample", detailsAreSample = false))
        assertFalse(SampleData.showBadge("20261201_P01_S01", detailsAreSample = false))
        assertFalse(SampleData.showBadge("videotest_20261201_120000", detailsAreSample = false))
    }

    @Test
    fun theBadgeAlwaysUsesTheSameWords() {
        assertEquals("Sample data", SampleData.BADGE)
        assertTrue(SampleData.SESSION_BANNER.contains("made up"))
        assertTrue(SampleData.SHOT_BANNER.contains("made up"))
        assertTrue(SampleData.FAKE_SLEEVE_BANNER.contains("made up"))
    }
}
