package radio.ks3ckc.jttyaf.ui.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * [enabledBandCount] — the "N of M enabled" figure and the "at least one band stays
 * enabled" guard. The hidden-band set is saved by name, so an install that hid 60m or 4m
 * before the band list became the JTTY plan still carries those names; they must not be
 * counted against the bands that are listed now.
 */
class EnabledBandCountTest {
    private val listed = listOf("40m", "20m", "6m")

    @Test
    fun nothingHidden_allEnabled() {
        assertThat(enabledBandCount(listed, emptySet())).isEqualTo(3)
    }

    @Test
    fun hiddenListedBand_isNotCounted() {
        assertThat(enabledBandCount(listed, setOf("6m"))).isEqualTo(2)
    }

    @Test
    fun hiddenBandThatIsNoLongerListed_changesNothing() {
        // Subtracting set sizes would report 1 of 3 here, with all three showing.
        assertThat(enabledBandCount(listed, setOf("60m", "4m"))).isEqualTo(3)
        assertThat(enabledBandCount(listed, setOf("60m", "4m", "6m"))).isEqualTo(2)
    }

    @Test
    fun everyListedBandHidden_isZero_whichTheGuardRefuses() {
        assertThat(enabledBandCount(listed, setOf("40m", "20m", "6m"))).isEqualTo(0)
        // Stale names alone never reach zero, so they can't lock the toggles.
        assertThat(enabledBandCount(listed, setOf("60m", "4m", "8m"))).isEqualTo(3)
    }
}
