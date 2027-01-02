package io.github.thawee.goodmiles.companion

import org.junit.Assert.*
import org.junit.Test

class PlannerAcknowledgementTest {
    private val baseline = TripPlanModel("North", stops = listOf(TripStopModel(1, "Pai")), tripId = "trip", revision = 4)
    private val sentPlan = baseline.copy(title = "North coast")
    private val sent = PlannerTrip("trip", TripPlanCodec.encode(sentPlan), dirty = true,
        baseline = TripPlanCodec.encode(baseline), synced = 10)
    private val accepted = sentPlan.copy(revision = 5,
        stops = listOf(baseline.stops.single().copy(visitedAtMs = 500, visitedByGps = true)))

    @Test fun editDuringPostKeepsNewerWorkAndMakesTheNextRetryMergeable() {
        val current = sent.edit(sentPlan.copy(title = "North coast weekend"))
        assertNull(reconcile(baseline, current.plan(), accepted))

        val acknowledged = requireNotNull(current.acknowledge(sent, accepted, 20))
        assertEquals("North coast weekend", acknowledged.plan().title)
        assertTrue(acknowledged.plan().stops.single().visitedByGps)
        assertTrue(acknowledged.dirty)
        assertEquals(accepted, TripPlanCodec.decode(requireNotNull(acknowledged.baseline)))
        assertEquals(20L, acknowledged.synced)

        val newerCabin = accepted.copy(revision = 6, packing = listOf("Water"))
        val retry = requireNotNull(reconcile(accepted, acknowledged.plan(), newerCabin))
        assertEquals("North coast weekend", retry.title)
        assertTrue(retry.stops.single().visitedByGps)
        assertEquals(listOf("Water"), retry.packing)
    }

    @Test fun acknowledgementNeverDiscardsConflictingProgressOrAnotherTrip() {
        val skipped = sent.edit(sentPlan.updateStopStatus(1, skipped = true))
        assertNull(skipped.acknowledge(sent, accepted, 20))
        assertNull(sent.copy(id = "other").acknowledge(sent, accepted, 20))
        assertNull(sent.acknowledge(sent, accepted.copy(tripId = "other"), 20))
        assertNull(sent.copy(baseline = null).acknowledge(sent, accepted, 20))
        assertNull(sent.copy(synced = 11).acknowledge(sent, accepted, 20))
    }

    @Test fun metadataChangesSurviveAcknowledgementWithoutQueuingAnotherPost() {
        val current = sent.copy(budget = 3500.0, start = "2027-01-02")
        val acknowledged = requireNotNull(current.acknowledge(sent, accepted, 20))
        assertEquals(accepted, acknowledged.plan())
        assertFalse(acknowledged.dirty)
        assertEquals(current.budget, acknowledged.budget, 0.0)
        assertEquals(current.start, acknowledged.start)
    }
}
