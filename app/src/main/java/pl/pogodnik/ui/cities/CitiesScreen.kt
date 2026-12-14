package pl.pogodnik.ui.cities

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import pl.pogodnik.R
import pl.pogodnik.domain.model.AddCityResult
import pl.pogodnik.domain.repository.CurrentLocationOutcome
import pl.pogodnik.ui.components.ScreenScaffold
import pl.pogodnik.ui.home.WeatherCard

@Composable
fun CitiesScreen(state: CitiesUiState, vm: CitiesViewModel, onBack: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.useCurrentLocation(onDone)
    }
    ScreenScaffold(title = stringResource(R.string.ui_nav_cities), onBack = onBack) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(padding),
        ) {
            item {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = vm::onQueryChange,
                    label = { Text(stringResource(R.string.ui_search_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { vm.onSubmit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            state.message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            if (state.searching) item { Text(stringResource(R.string.ui_searching)) }
            items(state.results, key = { "r-${it.location.latitude},${it.location.longitude},${it.name}" }) { r ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.add(r, onDone) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleMedium)
                        Text(listOfNotNull(r.region, r.countryCode).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    }
                    Text(stringResource(R.string.ui_action_add), color = MaterialTheme.colorScheme.primary)
                }
            }
            item {
                WeatherCard(stringResource(R.string.ui_my_location)) {
                    Text(state.currentLocation?.name ?: stringResource(R.string.ui_my_location_unset))
                    Button(
                        enabled = !state.locating,
                        onClick = {
                            permissionLauncher.launch(arrayOf(
                                android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                android.Manifest.permission.ACCESS_FINE_LOCATION,
                            ))
                        },
                    ) { Text(stringResource(if (state.locating) R.string.ui_locating else R.string.ui_use_my_location)) }
                    when (state.locationProblem) {
                        CurrentLocationOutcome.PermissionDenied -> LocationProblem(
                            stringResource(R.string.ui_location_denied),
                            stringResource(R.string.ui_open_app_settings),
                        ) {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.fromParts("package", context.packageName, null)))
                        }
                        CurrentLocationOutcome.LocationDisabled -> LocationProblem(
                            stringResource(R.string.ui_location_disabled),
                            stringResource(R.string.ui_open_location_settings),
                        ) { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                        CurrentLocationOutcome.Unavailable -> Text(stringResource(R.string.ui_location_unavailable),
                            color = MaterialTheme.colorScheme.error)
                        else -> Unit
                    }
                }
            }
            item {
                Text(
                    stringResource(R.string.ui_saved_cities, state.savedCities.size, AddCityResult.MAX_SAVED_CITIES),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            items(state.savedCities, key = { it.id }) { city ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(city.name, style = MaterialTheme.typography.titleMedium)
                        city.region?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    TextButton(onClick = { vm.move(city.id, -1) }) { Text("↑") }
                    TextButton(onClick = { vm.move(city.id, +1) }) { Text("↓") }
                    TextButton(onClick = { vm.remove(city.id) }) { Text(stringResource(R.string.ui_action_remove)) }
                }
            }
        }
    }
}

@Composable
private fun LocationProblem(message: String, action: String, onAction: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(message, color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = onAction) { Text(action) }
    }
}
