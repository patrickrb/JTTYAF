package com.k1af.ft8af.database;

import static com.google.common.truth.Truth.assertThat;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.k1af.ft8af.database.OperationBand.Band;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The band list is the JTTY dial plan, not the FT8/FT4/FT2 plan the app inherited
 * from FT8AF and shipped through 1.0.3 (a tester found every default on an FT8
 * frequency and no 7.090 anywhere). Covers the shipped asset, the default dial, the
 * move of a saved FT8-family dial onto its band's JTTY dial, and the custom-dial
 * storage the frequency picker now drives.
 */
@RunWith(RobolectricTestRunner.class)
public class OperationBandTest {

    /** The dials published for JTTY, as (band name -> Hz). See docs/jtty-protocol.md section 6. */
    private static Map<String, Long> jttyPlan() {
        Map<String, Long> plan = new LinkedHashMap<>();
        plan.put("160m", 1_838_000L);
        plan.put("80m", 3_575_000L);
        plan.put("40m", 7_090_000L);
        plan.put("30m", 10_140_000L);
        plan.put("20m", 14_090_000L);
        plan.put("17m", 18_100_000L);
        plan.put("15m", 21_090_000L);
        plan.put("12m", 24_920_000L);
        plan.put("10m", 28_090_000L);
        plan.put("6m", 50_160_000L);
        plan.put("2m", 144_160_000L);
        return plan;
    }

    private Context context;
    private ArrayList<Band> savedBandList;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        savedBandList = new ArrayList<>(OperationBand.bandList);
    }

    @After
    public void tearDown() {
        // bandList is process-wide; put back whatever the previous test left.
        OperationBand.bandList.clear();
        OperationBand.bandList.addAll(savedBandList);
    }

    /** A freshly loaded band list: the shipped asset plus any stored custom dials. */
    private OperationBand load() {
        return new OperationBand(context);
    }

    private static List<Band> builtIn(List<Band> bands) {
        List<Band> out = new ArrayList<>();
        for (Band b : bands) {
            if (!b.custom) out.add(b);
        }
        return out;
    }

    // ---- the shipped asset --------------------------------------------------

    @Test
    public void shippedBandList_isExactlyTheJttyPlan() {
        load();

        Map<String, Long> listed = new LinkedHashMap<>();
        for (Band b : builtIn(OperationBand.bandList)) {
            assertThat(listed).doesNotContainKey(b.waveLength); // one dial per band
            listed.put(b.waveLength, b.band);
            assertThat(b.marked).isTrue(); // each is its band's primary dial
        }
        assertThat(listed).containsExactlyEntriesIn(jttyPlan()).inOrder();
    }

    @Test
    public void shippedBandList_has40mOn7090() {
        // The dial the tester looked for and could not find.
        load();

        assertThat(OperationBand.getBandFreqForWaveLength("40m")).isEqualTo(7_090_000L);
    }

    @Test
    public void shippedBandList_offersNoRetiredDial() {
        load();

        for (Band b : builtIn(OperationBand.bandList)) {
            assertThat(OperationBand.isRetiredDial(b.band)).isFalse();
        }
    }

    @Test
    public void shippedBandNames_matchTheNamesDerivedFromFrequency() {
        // The pickers group by the listed name; logging and the retired-dial move derive
        // the name from the frequency. The two must agree, with no stray whitespace.
        load();

        for (Band b : builtIn(OperationBand.bandList)) {
            assertThat(b.waveLength)
                    .isEqualTo(com.k1af.ft8af.rigs.BaseRigOperation.getMeterFromFreq(b.band));
        }
    }

    // ---- default dial -------------------------------------------------------

    @Test
    public void defaultBand_isTheJttyMeetingPlace() {
        load();

        assertThat(OperationBand.getDefaultBand()).isEqualTo(14_090_000L);
        assertThat(OperationBand.getDefaultWaveLength()).isEqualTo("20m");
        assertThat(OperationBand.getBandFreqForWaveLength(OperationBand.getDefaultWaveLength()))
                .isEqualTo(OperationBand.getDefaultBand());
    }

    @Test
    public void outOfRangeIndex_fallsBackToTheJttyDefault() {
        OperationBand ob = load();

        assertThat(OperationBand.getBandFreq(-1)).isEqualTo(14_090_000L);
        assertThat(OperationBand.getBandFreq(OperationBand.bandList.size())).isEqualTo(14_090_000L);
        assertThat(ob.getBandByIndex(-1).band).isEqualTo(14_090_000L);
    }

    // ---- line endings -------------------------------------------------------

    @Test
    public void crlfLineEndings_doNotLeakIntoBandNames() {
        // What a Windows checkout with autocrlf bakes into the asset: split on '\n'
        // leaves a '\r' on every line.
        String[] lines = "# comment: with a colon\r\n*:14090000:20m\r\n :14095000:20m\r\n".split("\n");

        ArrayList<Band> bands = OperationBand.parseBandLines(lines);

        assertThat(bands).hasSize(2);
        assertThat(bands.get(0).waveLength).isEqualTo("20m");
        assertThat(bands.get(0).marked).isTrue();
        assertThat(bands.get(1).waveLength).isEqualTo("20m");
        // The leading space is the "not marked" flag and must survive the strip.
        assertThat(bands.get(1).marked).isFalse();
    }

    @Test
    public void stripLineEnd_removesOnlyTrailingWhitespace() {
        assertThat(OperationBand.stripLineEnd("*:1:20m\r")).isEqualTo("*:1:20m");
        assertThat(OperationBand.stripLineEnd(" :1:20m \t\r")).isEqualTo(" :1:20m");
        assertThat(OperationBand.stripLineEnd("*:1:20m")).isEqualTo("*:1:20m");
        assertThat(OperationBand.stripLineEnd(" \r")).isEmpty();
    }

    // ---- moving a saved dial off the retired FT8-family plan ------------------

    @Test
    public void retiredDials_areSortedForBinarySearch() {
        long[] dials = OperationBand.RETIRED_DIALS;
        for (int i = 1; i < dials.length; i++) {
            assertThat(dials[i]).isGreaterThan(dials[i - 1]);
        }
    }

    @Test
    public void retiredFt8Dial_movesToItsBandsJttyDial() {
        load();
        List<Band> bands = OperationBand.bandList;

        // The old defaults: FT8 on each band.
        assertThat(OperationBand.migrateRetiredDial(14_074_000L, bands)).isEqualTo(14_090_000L);
        assertThat(OperationBand.migrateRetiredDial(7_074_000L, bands)).isEqualTo(7_090_000L);
        assertThat(OperationBand.migrateRetiredDial(1_840_000L, bands)).isEqualTo(1_838_000L);
        assertThat(OperationBand.migrateRetiredDial(3_573_000L, bands)).isEqualTo(3_575_000L);
        assertThat(OperationBand.migrateRetiredDial(10_136_000L, bands)).isEqualTo(10_140_000L);
        assertThat(OperationBand.migrateRetiredDial(21_074_000L, bands)).isEqualTo(21_090_000L);
        assertThat(OperationBand.migrateRetiredDial(24_915_000L, bands)).isEqualTo(24_920_000L);
        assertThat(OperationBand.migrateRetiredDial(28_074_000L, bands)).isEqualTo(28_090_000L);
        assertThat(OperationBand.migrateRetiredDial(50_313_000L, bands)).isEqualTo(50_160_000L);
        assertThat(OperationBand.migrateRetiredDial(144_174_000L, bands)).isEqualTo(144_160_000L);
        // The old FT4 and FT2 dials sat in the same list and go the same way.
        assertThat(OperationBand.migrateRetiredDial(7_047_500L, bands)).isEqualTo(7_090_000L);
        assertThat(OperationBand.migrateRetiredDial(14_084_000L, bands)).isEqualTo(14_090_000L);
    }

    @Test
    public void everyRetiredDial_landsOnAJttyDialOrStaysPut() {
        load();
        List<Band> bands = OperationBand.bandList;

        for (long retired : OperationBand.RETIRED_DIALS) {
            long now = OperationBand.migrateRetiredDial(retired, bands);
            if (now != retired) {
                assertThat(jttyPlan().values()).contains(now);
                // Never a hop to another band.
                assertThat(com.k1af.ft8af.rigs.BaseRigOperation.getMeterFromFreq(now))
                        .isEqualTo(com.k1af.ft8af.rigs.BaseRigOperation.getMeterFromFreq(retired));
            }
        }
    }

    @Test
    public void jttyAndOffPlanDials_areLeftAlone() {
        load();
        List<Band> bands = OperationBand.bandList;

        assertThat(OperationBand.migrateRetiredDial(14_090_000L, bands)).isEqualTo(14_090_000L);
        assertThat(OperationBand.migrateRetiredDial(18_100_000L, bands)).isEqualTo(18_100_000L);
        // A dial that was never in either plan, e.g. one a CAT rig reported.
        assertThat(OperationBand.migrateRetiredDial(14_095_000L, bands)).isEqualTo(14_095_000L);
    }

    @Test
    public void retiredDialOnABandWithNoJttyDial_staysWhereItWas() {
        load();
        List<Band> bands = OperationBand.bandList;

        // 60 m, 4 m and 70 cm have no JTTY dial to move to.
        assertThat(OperationBand.migrateRetiredDial(5_357_000L, bands)).isEqualTo(5_357_000L);
        assertThat(OperationBand.migrateRetiredDial(70_154_000L, bands)).isEqualTo(70_154_000L);
        assertThat(OperationBand.migrateRetiredDial(432_174_000L, bands)).isEqualTo(432_174_000L);
    }

    @Test
    public void retiredDialSavedAsACustomDial_isTheOperatorsChoice() {
        load();
        List<Band> bands = new ArrayList<>(OperationBand.bandList);
        Band own = new Band(14_074_000L, "20m");
        own.custom = true;
        bands.add(own);

        assertThat(OperationBand.migrateRetiredDial(14_074_000L, bands)).isEqualTo(14_074_000L);
        // Only that one frequency is shielded.
        assertThat(OperationBand.migrateRetiredDial(14_080_000L, bands)).isEqualTo(14_090_000L);
    }

    @Test
    public void customDialOnABand_isNotMistakenForItsJttyDial() {
        // A marked custom dial listed ahead of the plan must not become the target.
        List<Band> bands = new ArrayList<>();
        Band own = new Band(14_100_000L, "20m");
        own.custom = true;
        own.marked = true;
        bands.add(own);
        Band jtty = new Band(14_090_000L, "20m");
        jtty.marked = true;
        bands.add(jtty);

        assertThat(OperationBand.migrateRetiredDial(14_074_000L, bands)).isEqualTo(14_090_000L);
    }

    @Test
    public void migration_withNoBandListLoaded_changesNothing() {
        assertThat(OperationBand.migrateRetiredDial(14_074_000L, new ArrayList<>()))
                .isEqualTo(14_074_000L);
        assertThat(OperationBand.migrateRetiredDial(14_074_000L, null)).isEqualTo(14_074_000L);
    }

    @Test
    public void migration_usesTheLoadedBandList() {
        load();

        assertThat(OperationBand.migrateRetiredDial(14_074_000L)).isEqualTo(14_090_000L);
    }

    // ---- custom dials (the storage the frequency picker drives) ---------------

    @Test
    public void customDial_isSavedListedAndRemoved() {
        OperationBand ob = load();
        int planSize = OperationBand.bandList.size();

        assertThat(ob.addCustomBand("5357000", "", 0)).isNull();

        // Survives a reload (it lives in SharedPreferences, not the asset).
        load();
        Band saved = OperationBand.bandList.get(OperationBand.bandList.size() - 1);
        assertThat(OperationBand.bandList).hasSize(planSize + 1);
        assertThat(saved.band).isEqualTo(5_357_000L);
        assertThat(saved.custom).isTrue();
        assertThat(saved.waveLength).isEqualTo("60m"); // blank label -> the band name

        assertThat(ob.removeCustomBand(5_357_000L, 0)).isTrue();
        assertThat(OperationBand.bandList).hasSize(planSize);
        assertThat(ob.removeCustomBand(5_357_000L, 0)).isFalse(); // already gone
    }

    @Test
    public void customDial_onAPlanFrequency_isNotListedTwice() {
        OperationBand ob = load();
        int planSize = OperationBand.bandList.size();
        try {
            assertThat(ob.addCustomBand("14090000", "", 0)).isNull();

            assertThat(OperationBand.bandList).hasSize(planSize);
        } finally {
            ob.removeCustomBand(14_090_000L, 0);
        }
    }

    @Test
    public void customDial_rejectsWhatIsNotAFrequency() {
        OperationBand ob = load();
        int planSize = OperationBand.bandList.size();

        assertThat(ob.addCustomBand("", "", 0)).isNotNull();
        assertThat(ob.addCustomBand("14.090", "", 0)).isNotNull(); // MHz, not whole Hz
        assertThat(ob.addCustomBand("12", "", 0)).isNotNull();     // below the accepted range
        assertThat(OperationBand.bandList).hasSize(planSize);
    }

    @Test
    public void customFreqParsing_acceptsWholeHzInRange() {
        assertThat(OperationBand.parseCustomFreq(" 14095000 ")).isEqualTo(14_095_000L);
        assertThat(OperationBand.parseCustomFreq("14.095")).isEqualTo(-1L);
        assertThat(OperationBand.parseCustomFreq(null)).isEqualTo(-1L);
        assertThat(OperationBand.isValidCustomFreq(14_095_000L)).isTrue();
        assertThat(OperationBand.isValidCustomFreq(-1L)).isFalse();
        assertThat(OperationBand.isValidCustomFreq(999L)).isFalse();
    }
}
