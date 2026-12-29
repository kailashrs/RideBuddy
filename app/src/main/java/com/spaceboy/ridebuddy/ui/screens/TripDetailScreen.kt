package com.spaceboy.ridebuddy.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import com.spaceboy.ridebuddy.data.DistanceUnits
import com.spaceboy.ridebuddy.data.Ride
import com.spaceboy.ridebuddy.data.RideRepository
import com.spaceboy.ridebuddy.data.TripRepository
import com.spaceboy.ridebuddy.data.TripSummary
import com.spaceboy.ridebuddy.data.rides
import com.spaceboy.ridebuddy.data.tripRoutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** One trip hosted inside the single-Activity Navigation 3 back stack. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripDetailScreen(
    tripId: Long,
    trips: List<TripSummary>,
    allRides: List<Ride>,
    units: DistanceUnits,
    mapReady: Boolean?,
    rideRepository: RideRepository,
    tripRepository: TripRepository,
    onRideSelected: (Ride) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val trip = trips.firstOrNull { it.trip.id == tripId }
    val rides = remember(trip, allRides) { trip?.rides(allRides).orEmpty() }
    val routes by produceState(emptyList<List<Pair<Double, Double>>>(), rides) {
        value = tripRoutes(rides) { rideRepository.samples(it) }
    }
    var loaded by remember { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(trip) {
        if (trip != null) loaded = true else if (loaded) onBack()
    }

    if (editing && trip != null) {
        TripEditorDialog(
            title = "Edit trip",
            initialName = trip.trip.name,
            initialRideIds = trip.rideIds,
            rides = allRides,
            units = units,
            onDismiss = { editing = false },
            onSave = { name, rideIds ->
                editing = false
                scope.launch { tripRepository.save(tripId, name, rideIds) }
            },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this trip?") },
            text = { Text("Its rides stay in History.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        scope.launch {
                            try {
                                tripRepository.delete(tripId)
                                onBack()
                            } catch (cancellation: CancellationException) {
                                throw cancellation
                            } catch (_: Exception) {
                                Toast.makeText(context, "This trip could not be deleted", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(trip?.trip?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { editing = true }, enabled = trip != null) {
                        Icon(Icons.Outlined.Edit, contentDescription = "Edit trip")
                    }
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuOpen = true }, enabled = trip != null) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Delete trip") },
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
        if (trip != null) {
            TripDetailContent(
                rides = rides,
                units = units,
                onRideSelected = onRideSelected,
                modifier = Modifier.padding(padding),
                routes = routes,
                mapReady = mapReady,
            )
        }
    }
}
