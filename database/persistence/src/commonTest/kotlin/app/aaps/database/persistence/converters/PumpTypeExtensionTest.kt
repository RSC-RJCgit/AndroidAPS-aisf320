package app.aaps.database.persistence.converters

import app.aaps.core.data.pump.defs.PumpType
import app.aaps.database.entities.embedments.InterfaceIDs
import kotlin.test.Test
import kotlin.test.assertEquals

internal class PumpTypeExtensionTest {

    @Test
    fun `domain round trip is stable for every PumpType value`() {
        PumpType.entries.forEach { original ->
            assertEquals(original, original.toDb().fromDb())
        }
    }

    @Test
    fun `entity round trip is stable for every value`() {
        // toDb() is injective, so every entity value that a domain value maps to round-trips. The
        // exception is TANDEM_T_MOBI_BT, an older spelling the entity enum keeps "for compatibility":
        // it reads back as the current value on purpose, so it cannot round-trip.
        InterfaceIDs.PumpType.entries
            .filterNot { it == InterfaceIDs.PumpType.TANDEM_T_MOBI_BT }
            .forEach { original ->
                assertEquals(original, original.fromDb().toDb())
            }
    }

    @Test
    fun `the old Tandem Mobi spelling is folded into the current one`() {
        // A row written with the old name still reads as the Tandem Mobi BT pump, and is stored under
        // the current name the next time it is written.
        assertEquals(PumpType.TANDEM_MOBI_BT, InterfaceIDs.PumpType.TANDEM_T_MOBI_BT.fromDb())
        assertEquals(InterfaceIDs.PumpType.TANDEM_MOBI_BT, InterfaceIDs.PumpType.TANDEM_T_MOBI_BT.fromDb().toDb())
    }

    @Test
    fun `every domain value maps to a distinct entity value - injective`() {
        val mapped = PumpType.entries.map { it.toDb() }
        assertEquals(mapped.size, mapped.toSet().size, "mapped values must be unique")
    }

    @Test
    fun `INSIGHT variants are a name-swapped bijection`() {
        // The domain "VIRTUAL"/plain names are swapped relative to the entity plain/"BLUETOOTH" names,
        // but the mapping is consistent in both directions (not lossy).
        assertEquals(InterfaceIDs.PumpType.ACCU_CHEK_INSIGHT, PumpType.ACCU_CHEK_INSIGHT_VIRTUAL.toDb())
        assertEquals(InterfaceIDs.PumpType.ACCU_CHEK_INSIGHT_BLUETOOTH, PumpType.ACCU_CHEK_INSIGHT.toDb())
        assertEquals(PumpType.ACCU_CHEK_INSIGHT_VIRTUAL, InterfaceIDs.PumpType.ACCU_CHEK_INSIGHT.fromDb())
        assertEquals(PumpType.ACCU_CHEK_INSIGHT, InterfaceIDs.PumpType.ACCU_CHEK_INSIGHT_BLUETOOTH.fromDb())
    }

    @Test
    fun `representative renamed values map across the naming differences`() {
        assertEquals(InterfaceIDs.PumpType.MEDTRONIC_512_517, PumpType.MEDTRONIC_512_712.toDb())
        assertEquals(InterfaceIDs.PumpType.EOPATCH2, PumpType.EOFLOW_EOPATCH2.toDb())
        assertEquals(InterfaceIDs.PumpType.MEDTRUM, PumpType.MEDTRUM_NANO.toDb())

        assertEquals(PumpType.MEDTRONIC_512_712, InterfaceIDs.PumpType.MEDTRONIC_512_517.fromDb())
        assertEquals(PumpType.EOFLOW_EOPATCH2, InterfaceIDs.PumpType.EOPATCH2.fromDb())
        assertEquals(PumpType.MEDTRUM_NANO, InterfaceIDs.PumpType.MEDTRUM.fromDb())
    }
}
