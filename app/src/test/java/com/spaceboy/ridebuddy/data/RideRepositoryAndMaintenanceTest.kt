package com.spaceboy.ridebuddy.data

import androidx.room3.Room
import com.spaceboy.ridebuddy.InMemoryDataStore
import com.spaceboy.ridebuddy.data.db.RawTelemetryDatabase
import com.spaceboy.ridebuddy.data.db.RideBuddyDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RideRepositoryAndMaintenanceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val historyDb = Room.inMemoryDatabaseBuilder(context, RideBuddyDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val rawDb = Room.inMemoryDatabaseBuilder(context, RawTelemetryDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val repository = RideRepository(historyDb, rawDb, scope)

    @After fun tearDown() {
        scope.cancel()
        historyDb.close()
        rawDb.close()
    }

    private fun sampleAt(timestampMillis: Long, speed: Double = 40.0) = RideSample(
        timestampMillis = timestampMillis,
        speedKph = speed,
        rpm = 4_500,
        throttlePercent = 25,
        mileageKilometresPerLitre = null,
        accelerationMetresPerSecondSquared = 0.0,
        latitude = 12.9716,
        longitude = 77.5946,
    )

    private fun rideAt(startedAt: Long) = Ride(
        id = 0,
        startedAtMillis = startedAt,
        endedAtMillis = startedAt + 600_000L,
        distanceKilometres = 8.4,
        averageSpeedKph = 50.4,
        maximumSpeedKph = 92.0,
        averageRpm = 4_800.0,
        maximumRpm = 8_200,
        averageThrottlePercent = 30.0,
        estimatedFuelLitres = 0.3,
        routePreview = listOf(RoutePoint(12.9716, 77.5946), RoutePoint(12.9800, 77.6000)),
    )

    @Test fun insertSamplesDeleteAndClearRoundTripAcrossBothDatabases() = runBlocking {
        val id = repository.insert(rideAt(1_000_000L), listOf(sampleAt(1_000_000L), sampleAt(1_000_500L, 48.0)))
        assertNotNull(repository.ride(id))
        assertEquals(2, repository.samples(id).size)

        val secondId = repository.insert(rideAt(2_000_000L), listOf(sampleAt(2_000_000L)))
        repository.delete(id)
        assertEquals(null, repository.ride(id))
        assertEquals(emptyList<RideSample>(), repository.samples(id))
        assertEquals(1, repository.samples(secondId).size)

        repository.clear()
        assertEquals(null, repository.ride(secondId))
        assertEquals(emptyList<RideSample>(), repository.samples(secondId))
    }

    @Test fun shorteningSampleRetentionPrunesOnlyOldSampleBlobs() = runBlocking {
        val now = 200L * MillisPerDay
        val oldId = repository.insert(rideAt(now - 45L * MillisPerDay), listOf(sampleAt(now - 45L * MillisPerDay)))
        val recentId = repository.insert(rideAt(now - 5L * MillisPerDay), listOf(sampleAt(now - 5L * MillisPerDay)))
        val settingsStore = InMemoryDataStore(AppSettings(sampleRetention = SampleRetention.Forever))
        val settingsRepo = AppSettingsRepository(settingsStore, scope)
        val maintenance = RideHistoryMaintenance(repository, settingsRepo, scope) { now }
        maintenance.start()

        assertEquals(1, repository.samples(oldId).size)
        assertEquals(1, repository.samples(recentId).size)

        settingsRepo.update { it.copy(sampleRetention = SampleRetention.ThirtyDays) }
        withTimeout(2_000) {
            while (repository.samples(oldId).isNotEmpty()) delay(10)
        }

        // Old summary and routePreview remain intact while its blob is pruned; recent ride is untouched.
        val oldRide = repository.ride(oldId)
        assertNotNull(oldRide)
        assertEquals(2, oldRide!!.routePreview.size)
        assertTrue(repository.samples(oldId).isEmpty())
        assertEquals(1, repository.samples(recentId).size)
    }
}
