package radio.ks3ckc.jttyaf.ui.components

import com.google.common.truth.Truth.assertThat
import com.k1af.ft8af.GeneralVariables
import com.k1af.ft8af.database.OperationBand
import com.k1af.ft8af.database.OperationBand.Band
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Decision logic behind the frequency picker: how the band list becomes tiles and
 * alternates now that it is the JTTY plan (one dial per band), and the custom-dial
 * entry that lets an operator add what the plan does not list. Robolectric because
 * GeneralVariables carries Android LiveData statics.
 */
@RunWith(RobolectricTestRunner::class)
class FrequencyPickerLogicTest {

    private var savedBandList = ArrayList<Band>()
    private var savedBand = 0L
    private var savedIndex = 0

    @Before
    fun saveGlobals() {
        savedBandList = ArrayList(OperationBand.bandList)
        savedBand = GeneralVariables.band
        savedIndex = GeneralVariables.bandListIndex
    }

    @After
    fun restoreGlobals() {
        OperationBand.bandList.clear()
        OperationBand.bandList.addAll(savedBandList)
        GeneralVariables.band = savedBand
        GeneralVariables.bandListIndex = savedIndex
    }

    private fun planDial(hz: Long, waveLength: String) = Band(hz, waveLength).apply { marked = true }

    private fun ownDial(hz: Long, label: String) = Band(hz, label).apply { custom = true }

    /** A cut-down JTTY plan: one marked dial per band. */
    private fun plan() = listOf(
        planDial(7_090_000L, "40m"),
        planDial(14_090_000L, "20m"),
        planDial(50_160_000L, "6m"),
    )

    private val nothingHidden: (String) -> Boolean = { false }

    // ---- tiles and alternates -------------------------------------------------

    @Test
    fun jttyPlan_isOneTilePerBandWithNoAlternates() {
        val groups = buildBandGroups(plan(), nothingHidden)

        assertThat(groups.map { it.waveLength }).containsExactly("40m", "20m", "6m").inOrder()
        assertThat(groups.map { it.primaryFreqHz })
            .containsExactly(7_090_000L, 14_090_000L, 50_160_000L).inOrder()
        assertThat(groups.map { it.primaryIndex }).containsExactly(0, 1, 2).inOrder()
        assertThat(hasAlternates(groups)).isFalse()
    }

    @Test
    fun hiddenBand_getsNoTile() {
        val groups = buildBandGroups(plan()) { it == "6m" }

        assertThat(groups.map { it.waveLength }).containsExactly("40m", "20m").inOrder()
    }

    @Test
    fun ownDialOnAListedBand_isAnAlternateOfThatBand() {
        val bands = plan() + ownDial(14_095_000L, "20m")

        val groups = buildBandGroups(bands, nothingHidden)

        val twenty = groups.single { it.waveLength == "20m" }
        // The JTTY dial stays the tile; the operator's dial is reached as an alternate.
        assertThat(twenty.primaryFreqHz).isEqualTo(14_090_000L)
        assertThat(twenty.alternates).containsExactly(3 to 14_095_000L)
        assertThat(hasAlternates(groups)).isTrue()
    }

    @Test
    fun ownDialOnAnUnlistedBand_getsItsOwnTile() {
        // 60 m has no JTTY dial; the operator's dial is the only way onto the band.
        val bands = plan() + ownDial(5_357_000L, "60m")

        val groups = buildBandGroups(bands, nothingHidden)

        val sixty = groups.single { it.waveLength == "60m" }
        assertThat(sixty.primaryIndex).isEqualTo(3)
        assertThat(sixty.primaryFreqHz).isEqualTo(5_357_000L)
        assertThat(sixty.alternates).isEmpty()
    }

    @Test
    fun rigReportedDial_isAnAlternateOfItsBand() {
        // What OperationBand.getIndexByFreq appends when a CAT rig reports an off-plan dial.
        val bands = plan() + Band(7_074_000L, "40m")

        val groups = buildBandGroups(bands, nothingHidden)

        assertThat(groups.single { it.waveLength == "40m" }.alternates)
            .containsExactly(3 to 7_074_000L)
    }

    @Test
    fun customDials_listsOnlyTheOperatorsOwn() {
        val own = ownDial(14_095_000L, "DX")
        val bands = plan() + own + Band(7_074_000L, "40m")

        assertThat(customDials(bands)).containsExactly(own)
        assertThat(customDials(plan())).isEmpty()
    }

    // ---- custom dial entry ----------------------------------------------------

    @Test
    fun preview_echoesTheEntryInMhzWithItsBand() {
        assertThat(customDialPreview("14095000")).isEqualTo("14.095000 MHz · 20m")
        assertThat(customDialPreview("7047500")).isEqualTo("7.047500 MHz · 40m")
        assertThat(customDialPreview(" 5357000 ")).isEqualTo("5.357000 MHz · 60m")
    }

    @Test
    fun preview_showsASlippedDigitForWhatItIs() {
        // kHz typed where Hz is wanted: accepted as a frequency, and visibly not 14 MHz.
        assertThat(customDialPreview("14095")).startsWith("0.014095 MHz")
    }

    @Test
    fun preview_isAbsentUntilTheEntryIsAFrequency() {
        assertThat(customDialPreview("")).isNull()
        assertThat(customDialPreview("14.095")).isNull() // whole Hz only
        assertThat(customDialPreview("999")).isNull() // below the accepted range
        assertThat(customDialPreview("99999999999")).isNull() // above it
    }

    // ---- index resync after the list is rebuilt -------------------------------

    @Test
    fun resync_findsTheCurrentDialAtItsNewPosition() {
        OperationBand.bandList.clear()
        OperationBand.bandList.addAll(plan())
        GeneralVariables.band = 50_160_000L
        GeneralVariables.bandListIndex = 7 // stale: the list was just rebuilt

        resyncBandIndex()

        assertThat(GeneralVariables.bandListIndex).isEqualTo(2)
    }

    @Test
    fun resync_onAFreshInstall_pointsAtTheDefaultDial() {
        // No saved dial: nothing has resolved the index, while the pill shows the default.
        OperationBand.bandList.clear()
        OperationBand.bandList.addAll(plan())
        GeneralVariables.band = OperationBand.DEFAULT_BAND
        GeneralVariables.bandListIndex = -1

        resyncBandIndex()

        assertThat(GeneralVariables.bandListIndex).isEqualTo(1) // the 20m tile
    }

    @Test
    fun resync_announcesTheIndexToObservers() {
        // The pickers read the index from a LiveData, not from the static field;
        // resolving it silently is what left every tile unhighlighted after launch.
        OperationBand.bandList.clear()
        OperationBand.bandList.addAll(plan())
        GeneralVariables.band = 7_090_000L
        GeneralVariables.bandListIndex = -1
        val announced = mutableListOf<Int>()

        resyncBandIndex { announced += it }

        assertThat(announced).containsExactly(0)
    }

    @Test
    fun resync_reListsADialTheRebuildDropped() {
        // A rig-reported dial is not in bands.txt, so a rebuild loses it; the app is
        // still on that frequency and the picker must still be able to show it.
        OperationBand.bandList.clear()
        OperationBand.bandList.addAll(plan())
        GeneralVariables.band = 14_074_000L
        GeneralVariables.bandListIndex = 3

        resyncBandIndex()

        assertThat(GeneralVariables.bandListIndex).isEqualTo(3)
        assertThat(OperationBand.bandList).hasSize(4)
        assertThat(OperationBand.bandList[3].band).isEqualTo(14_074_000L)
    }
}
