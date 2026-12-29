package com.spaceboy.ridebuddy.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.layout.NestedPrefetchScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.LocalParking
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.spaceboy.ridebuddy.R
import com.spaceboy.ridebuddy.data.AppSettings
import com.spaceboy.ridebuddy.data.DistanceUnits
import com.spaceboy.ridebuddy.data.MaxRoutePoints
import com.spaceboy.ridebuddy.data.Ride
import com.spaceboy.ridebuddy.data.RideEvent
import com.spaceboy.ridebuddy.data.RideEventDetector
import com.spaceboy.ridebuddy.data.RideEventType
import com.spaceboy.ridebuddy.data.RideRecorder
import com.spaceboy.ridebuddy.data.RideRepository
import com.spaceboy.ridebuddy.data.RideSample
import com.spaceboy.ridebuddy.data.TelemetryChartData
import com.spaceboy.ridebuddy.data.UnitFormatter
import com.spaceboy.ridebuddy.data.rideRoute
import com.spaceboy.ridebuddy.data.telemetryChartData
import com.spaceboy.ridebuddy.data.writeGpx
import com.spaceboy.ridebuddy.data.writeSampleCsv
import com.spaceboy.ridebuddy.ui.components.LineChart
import com.spaceboy.ridebuddy.ui.components.Metric
import com.spaceboy.ridebuddy.ui.components.RouteCard
import com.spaceboy.ridebuddy.ui.components.SectionHeader
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Entry-scoped state holder for one ride detail screen so decoded samples and downsampled
 * chart series survive configuration changes without re-reading the ProtoBuf blob.
 */
class RideDetailViewModel internal constructor(
    private val rideId: Long,
    private val rideRepository: RideRepository,
    private val rideRecorder: RideRecorder,
    private val settings: StateFlow<AppSettings>,
) : ViewModel() {
    private val mutableState = MutableStateFlow<RideDetailLoadState>(RideDetailLoadState.Loading)
    internal val state: StateFlow<RideDetailLoadState> = mutableState.asStateFlow()

    init {
        load()
    }

    fun load() {
        mutableState.value = RideDetailLoadState.Loading
        val units = settings.value.distanceUnits
        viewModelScope.launch {
            try {
                val loadedRide = rideRepository.ride(rideId)
                if (loadedRide == null) {
                    mutableState.value = RideDetailLoadState.Error("This ride is no longer available")
                    return@launch
                }
                val loadedSamples = rideRepository.samples(rideId)
                mutableState.value = RideDetailLoadState.Loaded(
                    withContext(Dispatchers.Default) {
                        buildRideDetailUiData(loadedRide, loadedSamples, units)
                    },
                )
                val namedRide = rideRecorder.refreshLocationLabels(loadedRide)
                val displayed = mutableState.value as? RideDetailLoadState.Loaded
                if (displayed?.data?.ride?.id == namedRide.id && namedRide != loadedRide) {
                    mutableState.value = RideDetailLoadState.Loaded(displayed.data.copy(ride = namedRide))
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                mutableState.value = RideDetailLoadState.Error("This ride could not be loaded")
            }
        }
    }

    suspend fun delete(): Result<Unit> = try {
        rideRepository.delete(rideId)
        Result.success(Unit)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (error: Exception) {
        Result.failure(error)
    }

    suspend fun exportToUri(context: Context, uri: Uri, format: RideExportFormat): Result<Unit> {
        val exportRide = (mutableState.value as? RideDetailLoadState.Loaded)?.data?.ride
            ?: rideRepository.ride(rideId)
            ?: return Result.failure(IllegalStateException("This ride is no longer available"))
        val exportSamples = rideRepository.samples(exportRide.id)
        return withContext(Dispatchers.IO) {
            try {
                checkNotNull(context.contentResolver.openOutputStream(uri)) { "Could not open the selected document" }
                    .bufferedWriter().use { writer ->
                        when (format) {
                            RideExportFormat.Csv -> writer.writeSampleCsv(exportSamples)
                            RideExportFormat.Gpx -> writer.writeGpx(exportRide, exportSamples)
                        }
                    }
                Result.success(Unit)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
    }

    companion object {
        fun factory(
            rideId: Long,
            rideRepository: RideRepository,
            rideRecorder: RideRecorder,
            settings: StateFlow<AppSettings>,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { RideDetailViewModel(rideId, rideRepository, rideRecorder, settings) }
        }
    }
}

/** One ride in detail: summary, route map, telemetry charts, export, share, and delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RideDetailScreen(
    rideId: Long,
    rideRepository: RideRepository,
    rideRecorder: RideRecorder,
    settingsFlow: StateFlow<AppSettings>,
    mapReady: Boolean?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val detailViewModel: RideDetailViewModel = viewModel(
        key = "ride-detail-$rideId",
        factory = RideDetailViewModel.factory(rideId, rideRepository, rideRecorder, settingsFlow),
    )
    val loadState by detailViewModel.state.collectAsStateWithLifecycle()
    val settings by settingsFlow.collectAsStateWithLifecycle()
    val units = settings.distanceUnits
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]

    val createCsvDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            scope.launch {
                detailViewModel.exportToUri(context, uri, RideExportFormat.Csv).onFailure {
                    Toast.makeText(context, it.message ?: "Could not export this ride", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    val createGpxDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        if (uri != null) {
            scope.launch {
                detailViewModel.exportToUri(context, uri, RideExportFormat.Gpx).onFailure {
                    Toast.makeText(context, it.message ?: "Could not export this ride", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    if (confirmDelete) {
        DeleteRideDialog(
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                scope.launch {
                    detailViewModel.delete().fold(
                        onSuccess = { onBack() },
                        onFailure = { Toast.makeText(context, "This ride could not be deleted", Toast.LENGTH_LONG).show() },
                    )
                }
            },
        )
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text("Ride details") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val loaded = (loadState as? RideDetailLoadState.Loaded)?.data
                    var menuOpen by remember { mutableStateOf(false) }
                    IconButton(
                        onClick = { loaded?.let { shareRide(context, it.ride, units, locale) } },
                        enabled = loaded != null,
                    ) {
                        Icon(Icons.Outlined.Share, contentDescription = "Share")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, enabled = loaded != null) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Export CSV") },
                                leadingIcon = { Icon(Icons.Outlined.TableChart, contentDescription = null) },
                                enabled = loaded?.hasSamples == true,
                                onClick = {
                                    menuOpen = false
                                    runCatching { createCsvDocument.launch("ride-$rideId.csv") }
                                        .onFailure { Toast.makeText(context, R.string.document_provider_unavailable, Toast.LENGTH_LONG).show() }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Export GPX") },
                                leadingIcon = { Icon(Icons.Outlined.Map, contentDescription = null) },
                                enabled = loaded?.hasLocations == true,
                                onClick = {
                                    menuOpen = false
                                    runCatching { createGpxDocument.launch("ride-$rideId.gpx") }
                                        .onFailure { Toast.makeText(context, R.string.document_provider_unavailable, Toast.LENGTH_LONG).show() }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete") },
                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                                onClick = { menuOpen = false; confirmDelete = true },
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        when (val state = loadState) {
            RideDetailLoadState.Loading -> {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            is RideDetailLoadState.Error -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(state.message, style = MaterialTheme.typography.titleMedium)
                    Button(onClick = detailViewModel::load) { Text("Retry") }
                }
            }
            is RideDetailLoadState.Loaded -> {
                RideDetailContent(
                    data = state.data,
                    units = units,
                    modifier = Modifier.padding(padding),
                    mapReady = mapReady,
                    onOpenParking = { openParking(context, state.data.ride) },
                )
            }
        }
    }
}

private fun shareRide(context: Context, ride: Ride, units: DistanceUnits, locale: Locale) {
    val summary = buildString {
        append("Ride: ${UnitFormatter.distance(ride.distanceKilometres, units, locale)}")
        append(" in ${formatDuration(ride.durationMillis)}, average ${UnitFormatter.speed(ride.averageSpeedKph, units, locale)}")
        ride.startArea?.let { append(" from $it") }
        ride.endArea?.let { append(" to $it") }
    }
    runCatching {
        context.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, summary),
                context.getString(R.string.ride_share_title),
            ),
        )
    }.onFailure {
        Toast.makeText(context, R.string.ride_share_unavailable, Toast.LENGTH_LONG).show()
    }
}

private fun openParking(context: Context, ride: Ride) {
    val latitude = ride.endLatitude ?: return
    val longitude = ride.endLongitude ?: return
    val label = Uri.encode(ride.endArea ?: "Parked motorcycle")
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, "geo:$latitude,$longitude?q=$latitude,$longitude($label)".toUri()))
    }.onFailure {
        Toast.makeText(context, R.string.parking_map_unavailable, Toast.LENGTH_LONG).show()
    }
}

internal sealed interface RideDetailLoadState {
    data object Loading : RideDetailLoadState
    data class Loaded(val data: RideDetailUiData) : RideDetailLoadState
    data class Error(val message: String) : RideDetailLoadState
}

internal data class RideDetailUiData(
    val ride: Ride,
    val hasSamples: Boolean,
    val hasLocations: Boolean,
    val routePoints: List<Pair<Double, Double>>,
    val speedValues: TelemetryChartData,
    val rpmValues: TelemetryChartData,
    val throttleValues: TelemetryChartData,
    val events: List<RideEvent>,
)

private fun buildRideDetailUiData(
    ride: Ride,
    samples: List<RideSample>,
    units: DistanceUnits,
): RideDetailUiData = RideDetailUiData(
    ride = ride,
    hasSamples = samples.isNotEmpty(),
    hasLocations = samples.any { it.latitude != null && it.longitude != null },
    routePoints = rideRoute(ride, samples, MaxRoutePoints),
    speedValues = telemetryChartData(samples, MaxChartPoints) { UnitFormatter.chartSpeed(it.speedKph, units) },
    rpmValues = telemetryChartData(samples, MaxChartPoints) { it.rpm.toDouble() },
    throttleValues = telemetryChartData(samples, MaxChartPoints) { it.throttlePercent.toDouble() },
    events = RideEventDetector.detect(samples).take(MaxVisibleEvents),
)

/** Roughly one point per pixel of chart width; more cannot be seen. */
private const val MaxChartPoints = 600

/** Events listed. A long ride can produce hundreds, which is not a readable list. */
private const val MaxVisibleEvents = 20

/**
 * No-op prefetch strategy used to bypass the LazyColumn prefetch scheduler for [RouteCard]'s
 * embedded Google Maps `MapView` (avoids `AndroidPrefetchScheduler` cancellation races).
 */
@OptIn(ExperimentalFoundationApi::class)
private val NoOpLazyListPrefetchStrategy = object : LazyListPrefetchStrategy {
    override fun LazyListPrefetchScope.onScroll(delta: Float, layoutInfo: LazyListLayoutInfo) = Unit
    override fun LazyListPrefetchScope.onVisibleItemsUpdated(layoutInfo: LazyListLayoutInfo) = Unit
    override fun NestedPrefetchScope.onNestedPrefetch(firstVisibleItemIndex: Int) = Unit
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun RideDetailContent(
    data: RideDetailUiData,
    units: DistanceUnits,
    modifier: Modifier = Modifier,
    mapReady: Boolean? = false,
    onOpenParking: () -> Unit,
) {
    val ride = data.ride
    val locale = LocalConfiguration.current.locales[0]
    val hasParking = ride.endLatitude != null && ride.endLongitude != null
    val listState = rememberLazyListState(prefetchStrategy = NoOpLazyListPrefetchStrategy)
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "header_info", contentType = "header") {
            Column {
                Text(ride.routeLabel(), style = MaterialTheme.typography.headlineSmall)
                Text(UnitFormatter.formatRideStart(ride.startedAtMillis), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (data.routePoints.size > 1) {
            item(key = "route_card", contentType = "route_map") {
                RouteCard(
                    routes = listOf(data.routePoints),
                    fullMapTitle = "Recorded route",
                    finishLabel = "Parking location",
                    mapDescription = "Recorded ride map with start and parking markers",
                    mapReady = mapReady,
                    onOpenParking = onOpenParking.takeIf { hasParking },
                )
            }
        }
        item(key = "ride_summary", contentType = "summary_card") {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val metrics = listOfNotNull(
                        "Distance" to UnitFormatter.distance(ride.distanceKilometres, units, locale),
                        "Duration" to formatDuration(ride.durationMillis),
                        "Average" to UnitFormatter.speed(ride.averageSpeedKph, units, locale),
                        "Top speed" to UnitFormatter.speed(ride.maximumSpeedKph, units, locale),
                        "Fuel (est.)" to UnitFormatter.fuel(ride.estimatedFuelLitres, units, locale),
                        "Mileage (est.)" to UnitFormatter.mileage(ride.averageMileageKilometresPerLitre, units, locale),
                        "Peak RPM" to ride.maximumRpm.toString(),
                        ride.zeroToSixtyMillis?.let { "0–60 km/h" to "%.1f s".format(locale, it / 1_000.0) },
                        ride.zeroToHundredMillis?.let { "0–100 km/h" to "%.1f s".format(locale, it / 1_000.0) },
                        ride.peakAccelerationG?.let { "Peak acceleration" to "%.2f g".format(locale, it) },
                        ride.peakBrakingG?.let { "Peak braking" to "%.2f g".format(locale, it) },
                    )
                    metrics.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            row.forEach { (label, value) -> Metric(label, value, Modifier.weight(1f)) }
                            if (row.size < 2) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        if (data.routePoints.size <= 1 && hasParking) {
            item(key = "parking", contentType = "action_buttons") {
                OutlinedButton(onClick = onOpenParking, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.LocalParking, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text("Parking location")
                }
            }
        }
        if (data.hasSamples) {
            item(key = "chart_speed", contentType = "telemetry_chart") {
                TelemetryChart("Speed", UnitFormatter.speedUnit(units), data.speedValues)
            }
            item(key = "chart_rpm", contentType = "telemetry_chart") {
                TelemetryChart("Engine speed", "rpm", data.rpmValues)
            }
            item(key = "chart_throttle", contentType = "telemetry_chart") {
                TelemetryChart("Throttle", "%", data.throttleValues)
            }
            item(key = "ride_events", contentType = "events_card") {
                Column {
                    SectionHeader("Hard acceleration & braking")
                    if (data.events.isEmpty()) {
                        Text("None detected on this ride", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    data.events.forEach { event ->
                        val label = if (event.type == RideEventType.HardAcceleration) "Hard acceleration" else "Hard braking"
                        Text(
                            "%s · %s · %+.1f m/s²".format(
                                locale,
                                UnitFormatter.formatTime(event.timestampMillis),
                                label,
                                event.accelerationMetresPerSecondSquared,
                            ),
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                }
            }
        } else {
            item(key = "telemetry_unavailable", contentType = "summary_card") {
                Text(
                    "Charts for this ride are no longer kept. Change how long detailed data is kept in Settings.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TelemetryChart(title: String, unit: String, series: TelemetryChartData) {
    val values = series.values
    val locale = LocalConfiguration.current.locales[0]
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            val maximum = values.filterNotNull().maxOrNull()
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                maximum?.let { "Peak %.0f%s%s".format(locale, it, if (unit == "%") "" else " ", unit) } ?: "No data",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LineChart(
                values = values,
                timestampsMillis = series.timestampsMillis,
                height = 140.dp,
                topPadding = 12.dp,
                color = color,
                contentDescription = maximum?.let {
                    "%s over the duration of the ride; peak %.0f %s".format(locale, title, it, unit)
                } ?: "$title data unavailable",
                strokeWidth = 4f,
                fillAlpha = 0.2f,
                drawBaseline = true,
                baselineColor = grid,
            )
            if (series.timestampsMillis.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(UnitFormatter.formatTime(series.timestampsMillis.first()), style = MaterialTheme.typography.labelSmall)
                    Text(UnitFormatter.formatTime(series.timestampsMillis.last()), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun DeleteRideDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
        title = { Text("Delete this ride?") },
        text = {
            Text(
                "This permanently removes the ride, its route and its ride data from this " +
                    "device, and takes its distance and fuel out of your totals and records. " +
                    "Export it first if you want to keep it.",
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

enum class RideExportFormat { Csv, Gpx }
