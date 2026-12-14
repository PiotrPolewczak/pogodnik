package pl.pogodnik.ui.background

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.pogodnik.data.backgrounds.BackgroundScene
import pl.pogodnik.data.backgrounds.CityBackgroundArchive
import pl.pogodnik.data.backgrounds.CityBackgroundImportResult
import pl.pogodnik.data.backgrounds.CityBackgroundModel
import pl.pogodnik.data.backgrounds.CityBackgroundPack
import pl.pogodnik.data.backgrounds.CityBackgroundStore
import pl.pogodnik.data.backgrounds.CityBackgroundSummary
import pl.pogodnik.data.backgrounds.CitySceneMeta
import pl.pogodnik.data.backgrounds.GenerationMode
import pl.pogodnik.data.backgrounds.KieAiClient
import pl.pogodnik.data.backgrounds.KieAiException
import pl.pogodnik.data.secrets.SecretName
import pl.pogodnik.data.secrets.SecretStore
import pl.pogodnik.domain.model.SavedCity
import pl.pogodnik.domain.model.WeatherIconCategory
import pl.pogodnik.ui.components.ScreenScaffold
import pl.pogodnik.ui.home.WeatherCard
import pl.pogodnik.work.CityBackgroundScheduler
import pl.pogodnik.work.CityGenerationProgress

/**
 * Ekran Ustawienia › Wygląd › „Tła dla miast” (zad. 5.2):
 * - zarządzanie własnym kluczem API `kie.ai` (BYOK w [SecretStore]) i sprawdzenie kredytów,
 * - wybór zapisanego miasta i stylu (zamknięty szablon promptu, bez wolnego pola tekstowego),
 * - krok 1: próbka 1 obrazu (`clear_day`) z podglądem aplikacji i widżetu,
 * - krok 2: pakiet 6 lub 18 scen w tle z paskiem postępu, anulowaniem i wznawianiem,
 * - import/eksport paczek `.zip` przez SAF (działa także bez klucza API),
 * - siatka scen z opcją ponownego wygenerowania pojedynczego obrazu oraz lista zapisanych miast.
 */
@Composable
fun CityBackgroundsScreen(
    cities: List<SavedCity>,
    activeCityId: String?,
    initialStyle: String,
    store: CityBackgroundStore,
    secretStore: SecretStore? = null,
    kieAiClient: KieAiClient? = null,
    archive: CityBackgroundArchive? = null,
    weatherBackgroundEnabled: Boolean = true,
    activeBackgroundStyle: String = initialStyle,
    onActivateStyle: (cityId: String, style: String) -> Unit = { _, _ -> },
    onBackgroundsChanged: () -> Unit = {},
    onBack: () -> Unit,
    progressOverride: CityGenerationProgress? = null,
    onStartGeneration: ((SavedCity, String, CityBackgroundPack, GenerationMode, BackgroundScene?, String) -> Unit)? = null,
    onCancelGeneration: ((String, String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val revision by store.revision.collectAsState()

    var hasKey by remember { mutableStateOf(false) }
    val keyState = rememberTextFieldState()
    var keyMessage by remember { mutableStateOf<String?>(null) }
    var checkingCredits by remember { mutableStateOf(false) }

    LaunchedEffect(secretStore) {
        hasKey = secretStore?.contains(SecretName.KIE_AI_API_KEY) == true
    }

    val styleOptions = remember { listOf("city", "painterly", "photo", "minimal") }
    var selectedCityId by remember(cities, activeCityId) {
        mutableStateOf(
            activeCityId?.takeIf { id -> cities.any { it.id == id } }
                ?: cities.firstOrNull()?.id,
        )
    }
    var selectedStyle by remember(initialStyle) {
        mutableStateOf(if (initialStyle in styleOptions) initialStyle else "city")
    }
    var selectedModel by remember { mutableStateOf(CityBackgroundModel.NANO_BANANA_2) }
    var selectedPack by remember { mutableStateOf(CityBackgroundPack.BASIC_6) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var askDelete by remember { mutableStateOf(false) }
    var previewScene by remember { mutableStateOf<BackgroundScene?>(null) }
    var previewWideInitial by remember { mutableStateOf(false) }

    val selectedCity = cities.firstOrNull { it.id == selectedCityId }
    val selectedCityKey = selectedCity?.let(CityBackgroundStore::storageKey)

    val observedProgress by remember(selectedCityKey, selectedStyle, progressOverride) {
        if (progressOverride != null || selectedCityKey == null) {
            flowOf(progressOverride)
        } else {
            runCatching { CityBackgroundScheduler.observe(context, selectedCityKey, selectedStyle) }
                .getOrElse { flowOf(null) }
        }
    }.collectAsState(initial = progressOverride)
    val progress = progressOverride ?: observedProgress

    val savedSets by produceState<List<CityBackgroundSummary>>(emptyList(), revision) {
        value = store.listSaved()
    }
    val existingScenes = remember(selectedCityKey, selectedStyle, revision) {
        if (selectedCityKey == null) emptySet() else store.existingScenes(selectedCityKey, selectedStyle)
    }
    val samplePortrait = remember(selectedCityKey, selectedStyle, revision) {
        selectedCityKey?.let { store.existingFile(it, selectedStyle, BackgroundScene.SAMPLE, wide = false) }
    }
    val sampleWide = remember(selectedCityKey, selectedStyle, revision) {
        selectedCityKey?.let { store.existingFile(it, selectedStyle, BackgroundScene.SAMPLE, wide = true) }
    }

    val enqueueGen: (SavedCity, String, CityBackgroundPack, GenerationMode, BackgroundScene?) -> Unit =
        if (onStartGeneration != null) {
            { city, style, pack, mode, scene -> onStartGeneration(city, style, pack, mode, scene, selectedModel.id) }
        } else {
            { city, style, pack, mode, scene ->
                CityBackgroundScheduler.enqueue(context, city, style, pack, mode, scene, selectedModel.id)
            }
        }
    // Jedna praca na (miasto, styl) z `ExistingWorkPolicy.KEEP` — nowe zlecenie w trakcie generowania byłoby
    // po cichu pominięte, więc mówimy o tym wprost.
    val startGen: (SavedCity, String, CityBackgroundPack, GenerationMode, BackgroundScene?) -> Unit = { city, style, pack, mode, scene ->
        if (progress?.running == true) {
            statusMessage = "Trwa generowanie dla tego miasta i stylu — poczekaj na koniec albo anuluj."
        } else {
            enqueueGen(city, style, pack, mode, scene)
        }
    }
    val cancelGen: (String, String) -> Unit =
        onCancelGeneration ?: { cityKey, style ->
            CityBackgroundScheduler.cancel(context, cityKey, style)
        }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val city = selectedCity ?: return@rememberLauncherForActivityResult
        if (uri != null && archive != null) {
            scope.launch {
                statusMessage = importZipFromUri(context, archive, city, selectedStyle, uri)
                onBackgroundsChanged()
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(CityBackgroundArchive.ZIP_MIME_TYPE)) { uri ->
        val city = selectedCity ?: return@rememberLauncherForActivityResult
        val cityKey = selectedCityKey ?: return@rememberLauncherForActivityResult
        if (uri != null && archive != null) {
            scope.launch {
                statusMessage = exportZipToUri(context, archive, cityKey, selectedStyle, uri)
            }
        }
    }

    ScreenScaffold(title = "Tła dla miast", onBack = onBack) {
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 1. Karta klucza API kie.ai (BYOK)
            item(key = "api_key") {
                WeatherCard("Klucz API kie.ai (opcjonalny)") {
                    Text(
                        if (hasKey) {
                            "Klucz zapisany na tym urządzeniu (zaszyfrowany w Android Keystore, poza kopią zapasową)."
                        } else {
                            "Podaj własny klucz API kie.ai, aby generować tła w aplikacji. Bez klucza możesz importować gotowe paczki ZIP."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedSecureTextField(
                        state = keyState,
                        label = { Text(if (hasKey) "Nowy klucz kie.ai" else "Klucz API kie.ai") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            enabled = secretStore != null && keyState.text.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    secretStore?.set(SecretName.KIE_AI_API_KEY, keyState.text.toString())
                                    keyState.clearText()
                                    hasKey = true
                                    keyMessage = "Zapisano klucz kie.ai."
                                }
                            },
                        ) { Text("Zapisz klucz") }
                        OutlinedButton(
                            enabled = kieAiClient != null && !checkingCredits && (hasKey || keyState.text.isNotBlank()),
                            onClick = {
                                scope.launch {
                                    checkingCredits = true
                                    keyMessage = null
                                    val candidate = keyState.text.toString().trim()
                                        .ifEmpty { secretStore?.get(SecretName.KIE_AI_API_KEY).orEmpty() }
                                    keyMessage = runCatching {
                                        val balance = kieAiClient!!.credits(candidate)
                                        String.format(Locale.forLanguageTag("pl"), "Saldo kie.ai: %.1f kredytu.", balance)
                                    }.getOrElse { err ->
                                        (err as? KieAiException)?.reason?.userMessage ?: "Nie udało się sprawdzić salda."
                                    }
                                    checkingCredits = false
                                }
                            },
                        ) { Text(if (checkingCredits) "Sprawdzam…" else "Sprawdź kredyty") }
                        if (hasKey) {
                            TextButton(onClick = {
                                scope.launch {
                                    secretStore?.remove(SecretName.KIE_AI_API_KEY)
                                    hasKey = false
                                    keyMessage = "Usunięto klucz. Zapisane obrazy miast zostały zachowane."
                                }
                            }) { Text("Usuń klucz") }
                        }
                    }
                    keyMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }

            // 2. Karta wyboru miasta, stylu, próbki, pakietu i ZIP
            item(key = "generator") {
                WeatherCard("Miasto i styl") {
                    if (cities.isEmpty()) {
                        Text(
                            "Brak zapisanych miast. Dodaj miasto w zakładce „Miasta”, aby wygenerować lub zaimportować dla niego tła.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            cities.forEach { city ->
                                FilterChip(
                                    selected = city.id == selectedCityId,
                                    onClick = { selectedCityId = city.id; statusMessage = null },
                                    label = { Text(city.name, maxLines = 1) },
                                )
                            }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            styleOptions.forEach { style ->
                                FilterChip(
                                    selected = style == selectedStyle,
                                    onClick = { selectedStyle = style; statusMessage = null },
                                    label = { Text(BackgroundStyles.LABELS[style] ?: style) },
                                )
                            }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CityBackgroundModel.entries.forEach { model ->
                                FilterChip(
                                    selected = model == selectedModel,
                                    onClick = { selectedModel = model },
                                    label = { Text(model.label) },
                                )
                            }
                        }
                        val perImg = String.format(Locale.forLanguageTag("pl"), "%.1f", selectedModel.creditsPerImage)
                        val cost6 = String.format(Locale.forLanguageTag("pl"), "%.1f", selectedModel.creditsPerImage * 6)
                        val cost18 = String.format(Locale.forLanguageTag("pl"), "%.1f", selectedModel.creditsPerImage * 18)
                        Text(
                            "Generowane obrazy to artystyczna wizja AI „w stylu” wybranego miasta (inspirowana jego architekturą, " +
                                "nie jest to rzeczywiste zdjęcie konkretnego widoku). " +
                                "Szacunek ${selectedModel.id}: ~$perImg kr./scenę (6 scen ≈ $cost6 kr., 18 scen ≈ $cost18 kr.).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        // Krok 1: Próbka (clear_day)
                        val isRunning = progress?.running == true
                        val isCurrentSetActive = selectedCity != null &&
                            weatherBackgroundEnabled &&
                            activeBackgroundStyle == selectedStyle &&
                            activeCityId == selectedCity.id
                        if (selectedCity != null && existingScenes.isNotEmpty()) {
                            if (isCurrentSetActive) {
                                Text(
                                    "✓ Aktywne tło w aplikacji i widżetach (${selectedCity.name} · ${BackgroundStyles.LABELS[selectedStyle] ?: selectedStyle}).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                Button(
                                    onClick = {
                                        onActivateStyle(selectedCity.id, selectedStyle)
                                        statusMessage = "Ustawiono tło „${selectedCity.name} · ${BackgroundStyles.LABELS[selectedStyle] ?: selectedStyle}” jako aktywne."
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("Ustaw jako aktywne tło") }
                            }
                        }
                        Text("Krok 1 — Próbka (bezchmurny dzień)", style = MaterialTheme.typography.titleSmall)
                        if (samplePortrait != null) {
                            SamplePreviewRow(
                                portrait = samplePortrait,
                                wide = sampleWide,
                                revision = revision,
                                onOpenPreview = { wide ->
                                    previewWideInitial = wide
                                    previewScene = BackgroundScene.SAMPLE
                                },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = selectedCity != null && hasKey && !isRunning,
                                onClick = {
                                    selectedCity?.let {
                                        statusMessage = null
                                        startGen(it, selectedStyle, selectedPack, GenerationMode.SAMPLE, null)
                                    }
                                },
                            ) { Text(if (samplePortrait == null) "Wygeneruj próbkę (1 obraz)" else "Nowa próbka") }
                        }

                        // Krok 2: Pakiet i postęp
                        Text("Krok 2 — Pakiet scen", style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CityBackgroundPack.entries.forEach { pack ->
                                FilterChip(
                                    selected = selectedPack == pack,
                                    onClick = { selectedPack = pack },
                                    label = { Text(pack.label) },
                                )
                            }
                        }

                        if (progress != null) {
                            GenerationProgressBox(
                                progress = progress,
                                onCancel = { selectedCityKey?.let { cancelGen(it, selectedStyle) } },
                            )
                        }

                        val doneInPack = selectedPack.scenes.count { it in existingScenes }
                        val totalInPack = selectedPack.scenes.size
                        val packComplete = doneInPack == totalInPack
                        Button(
                            enabled = selectedCity != null && hasKey && !isRunning && !packComplete,
                            onClick = {
                                selectedCity?.let {
                                    statusMessage = null
                                    startGen(it, selectedStyle, selectedPack, GenerationMode.PACK, null)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                when {
                                    packComplete -> "Pakiet kompletny ($doneInPack/$totalInPack)"
                                    doneInPack > 0 -> "Dokończ ($doneInPack/$totalInPack)"
                                    else -> "Wygeneruj pakiet ($totalInPack scen)"
                                },
                            )
                        }

                        // Import / Eksport ZIP / Usuń
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                enabled = selectedCity != null && archive != null && !isRunning,
                                onClick = {
                                    importLauncher.launch(arrayOf(CityBackgroundArchive.ZIP_MIME_TYPE, "application/octet-stream"))
                                },
                            ) { Text("Importuj ZIP") }
                            OutlinedButton(
                                enabled = selectedCity != null && archive != null && existingScenes.isNotEmpty() && !isRunning,
                                onClick = {
                                    selectedCity?.let {
                                        exportLauncher.launch(CityBackgroundArchive.suggestedZipName(it.name, selectedStyle))
                                    }
                                },
                            ) { Text("Eksportuj ZIP") }
                            if (existingScenes.isNotEmpty()) {
                                TextButton(
                                    enabled = !isRunning,
                                    onClick = { askDelete = true },
                                ) { Text("Usuń tła miasta") }
                            }
                        }
                        statusMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }

            // 3. Siatka scen wybranego miasta (z regeneracją pojedynczej sceny)
            if (selectedCity != null && selectedCityKey != null) {
                item(key = "scenes") {
                    val scenesToShow = remember(selectedPack, existingScenes) {
                        (selectedPack.scenes + existingScenes).distinct()
                    }
                    WeatherCard("Sceny: ${selectedCity.name} (${existingScenes.size}/${selectedPack.scenes.size})") {
                        if (existingScenes.isNotEmpty()) {
                            Text(
                                "Dotknij miniatury, aby obejrzeć obraz w całości (widok aplikacji i widżetu).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val isRunning = progress?.running == true
                        scenesToShow.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { scene ->
                                    val file = remember(selectedCityKey, selectedStyle, scene, revision) {
                                        store.existingFile(selectedCityKey, selectedStyle, scene, wide = false)
                                    }
                                    SceneTile(
                                        scene = scene,
                                        file = file,
                                        revision = revision,
                                        canRegenerate = hasKey && !isRunning,
                                        onOpenPreview = {
                                            if (file != null) {
                                                previewWideInitial = false
                                                previewScene = scene
                                            }
                                        },
                                        onRegenerate = {
                                            statusMessage = null
                                            startGen(selectedCity, selectedStyle, selectedPack, GenerationMode.SINGLE, scene)
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (pair.size == 1) Box(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            // 4. Zapisane zestawy na urządzeniu
            if (savedSets.isNotEmpty()) {
                item(key = "saved") {
                    WeatherCard("Zapisane zestawy na urządzeniu") {
                        savedSets.forEach { summary ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val matching = cities.firstOrNull { CityBackgroundStore.storageKey(it) == summary.cityId }
                                        if (matching != null) selectedCityId = matching.id
                                        if (summary.style in styleOptions) selectedStyle = summary.style
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${summary.cityName} · ${BackgroundStyles.LABELS[summary.style] ?: summary.style}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${summary.availableScenes.size}/${summary.expectedCount} scen · ${formatSize(summary.sizeBytes)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = {
                                    val matching = cities.firstOrNull { CityBackgroundStore.storageKey(it) == summary.cityId }
                                    if (matching != null) {
                                        selectedCityId = matching.id
                                        if (summary.style in styleOptions) selectedStyle = summary.style
                                        onActivateStyle(matching.id, summary.style)
                                        statusMessage = "Ustawiono tło „${summary.cityName} · ${BackgroundStyles.LABELS[summary.style] ?: summary.style}” jako aktywne."
                                    }
                                }) { Text("Ustaw") }
                                TextButton(onClick = {
                                    scope.launch {
                                        store.delete(summary.cityId, summary.style)
                                        onBackgroundsChanged()
                                    }
                                }) { Text("Usuń") }
                            }
                        }
                    }
                }
            }
        }
    }

    val openPreview = previewScene
    if (openPreview != null && selectedCity != null && selectedCityKey != null) {
        val ordered = remember(selectedPack, existingScenes) {
            (selectedPack.scenes + existingScenes).distinct().filter { it in existingScenes }
        }
        if (ordered.isNotEmpty()) {
            val activeScene = if (openPreview in ordered) openPreview else ordered.first()
            SceneLightboxDialog(
                cityName = selectedCity.name,
                style = selectedStyle,
                cityKey = selectedCityKey,
                scenes = ordered,
                currentScene = activeScene,
                initialWide = previewWideInitial,
                store = store,
                revision = revision,
                canRegenerate = hasKey && progress?.running != true,
                onSelectScene = { previewScene = it },
                onDeleteScene = { scene, reported ->
                    scope.launch {
                        store.deleteScene(selectedCityKey, selectedStyle, scene)
                        onBackgroundsChanged()
                        statusMessage = if (reported) {
                            "Obraz „${sceneLabel(scene)}” usunięty i zgłoszony. Możesz go wygenerować ponownie."
                        } else {
                            "Usunięto obraz „${sceneLabel(scene)}”."
                        }
                    }
                    previewScene = null
                },
                onRegenerate = { scene ->
                    previewScene = null
                    statusMessage = null
                    startGen(selectedCity, selectedStyle, selectedPack, GenerationMode.SINGLE, scene)
                },
                onDismiss = { previewScene = null },
            )
        }
    }

    if (askDelete && selectedCity != null && selectedCityKey != null) {
        AlertDialog(
            onDismissRequest = { askDelete = false },
            title = { Text("Usunąć tła miasta?") },
            text = {
                Text(
                    "Usunięte zostaną obrazy dla „${selectedCity.name}” w stylu „${BackgroundStyles.LABELS[selectedStyle] ?: selectedStyle}”. " +
                        "Ekran główny i widżety wrócą do wbudowanego stylu.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askDelete = false
                    scope.launch {
                        store.delete(selectedCityKey, selectedStyle)
                        statusMessage = "Usunięto tła miasta ${selectedCity.name}."
                        onBackgroundsChanged()
                    }
                }) { Text("Usuń") }
            },
            dismissButton = { TextButton(onClick = { askDelete = false }) { Text("Anuluj") } },
        )
    }
}

@Composable
private fun SamplePreviewRow(
    portrait: File,
    wide: File?,
    revision: Long,
    onOpenPreview: (wide: Boolean) -> Unit,
) {
    val portraitImg = rememberDecodedThumb(portrait, maxSidePx = 420, revision = revision)
    val wideImg = wide?.let { rememberDecodedThumb(it, maxSidePx = 420, revision = revision) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
        Column(horizontalAlignment = Alignment.Start, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Aplikacja (9:16)", style = MaterialTheme.typography.labelSmall)
            if (portraitImg != null) {
                Image(
                    bitmap = portraitImg,
                    contentDescription = "Podgląd próbki aplikacji",
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.BottomCenter,
                    modifier = Modifier
                        .height(200.dp)
                        .aspectRatio(9f / 16f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onOpenPreview(false) },
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Widżet (1,6:1)", style = MaterialTheme.typography.labelSmall)
            val img = wideImg ?: portraitImg
            if (img != null) {
                Image(
                    bitmap = img,
                    contentDescription = "Podgląd próbki widżetu",
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.BottomCenter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.6f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onOpenPreview(true) },
                )
            }
        }
    }
}

/** Pełnoekranowa galeria wygenerowanych scen: cały obraz 9:16 lub kadr widżetu 1,6:1 bez przycinania. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SceneLightboxDialog(
    cityName: String,
    style: String,
    cityKey: String,
    scenes: List<BackgroundScene>,
    currentScene: BackgroundScene,
    initialWide: Boolean,
    store: CityBackgroundStore,
    revision: Long,
    canRegenerate: Boolean,
    onSelectScene: (BackgroundScene) -> Unit,
    onRegenerate: (BackgroundScene) -> Unit,
    onDeleteScene: (BackgroundScene, reported: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var showWide by remember(currentScene, initialWide) { mutableStateOf(initialWide) }
    var askReport by remember(currentScene) { mutableStateOf(false) }
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val meta by produceState<CitySceneMeta?>(null, cityKey, style, currentScene, revision) {
        value = store.readManifest(cityKey, style)?.scenes?.get(currentScene.key)
    }
    val idx = scenes.indexOf(currentScene).coerceAtLeast(0)
    val file = remember(cityKey, style, currentScene, showWide, revision) {
        store.existingFile(cityKey, style, currentScene, wide = showWide)
            ?: store.existingFile(cityKey, style, currentScene, wide = false)
    }
    val bitmap = file?.let { rememberDecodedThumb(it, maxSidePx = 1440, revision = revision) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black,
            contentColor = Color.White,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${sceneLabel(currentScene)} (${idx + 1}/${scenes.size})",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                        Text(
                            "$cityName · ${BackgroundStyles.LABELS[style] ?: style}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f),
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("Zamknij") }
                }
                // FlowRow: na ekranie zewnętrznym (360 dp) przycisk zgłoszenia przechodzi do nowej linii zamiast ściskać tytuł.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = !showWide,
                        onClick = { showWide = false },
                        label = { Text("Aplikacja (9:16)") },
                    )
                    FilterChip(
                        selected = showWide,
                        onClick = { showWide = true },
                        label = { Text("Widżet (1,6:1)") },
                    )
                    TextButton(onClick = { askReport = true }) { Text("Zgłoś / usuń") }
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = "Pełny podgląd: ${sceneLabel(currentScene)}",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Text("Wczytywanie obrazu…", color = Color.White.copy(alpha = 0.7f))
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        enabled = scenes.size > 1,
                        onClick = { onSelectScene(scenes[(idx - 1 + scenes.size) % scenes.size]) },
                    ) { Text("← Poprzednie") }
                    if (canRegenerate) {
                        TextButton(onClick = { onRegenerate(currentScene) }) { Text("Wygeneruj ponownie") }
                    }
                    OutlinedButton(
                        enabled = scenes.size > 1,
                        onClick = { onSelectScene(scenes[(idx + 1) % scenes.size]) },
                    ) { Text("Następne →") }
                }
            }
        }
    }

    // Polityka Google Play dla treści AI: zgłoszenie bez wychodzenia z aplikacji usuwa obraz z telefonu;
    // opcjonalnie otwiera gotowe zgłoszenie (model, id zadania, scena — bez obrazu i bez nazwy miasta).
    if (askReport) {
        AlertDialog(
            onDismissRequest = { askReport = false },
            title = { Text("Zgłoś lub usuń obraz") },
            text = {
                Text(
                    "Obraz wygenerowany przez AI zostanie usunięty z telefonu (ekran główny i widżety wrócą do innej sceny). " +
                        "Przy zgłoszeniu otworzymy też formularz na GitHubie z modelem i numerem zadania — bez obrazu i nazwy miasta.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askReport = false
                    val m = meta
                    val title = "Zgłoszenie obrazu AI: ${currentScene.key} (${m?.model ?: "nieznany model"})"
                    val body = listOf(
                        "Model: ${m?.model ?: "?"}",
                        "Zadanie kie.ai: ${m?.taskId?.ifBlank { "?" } ?: "?"}",
                        "Scena: ${currentScene.key}",
                        "Styl: $style",
                        "Data: ${m?.dateIso ?: "?"}",
                        "",
                        "Co jest nie tak z obrazem:",
                        "",
                    ).joinToString("\n")
                    val url = android.net.Uri.parse("${pl.pogodnik.BuildConfig.REPO_URL}/issues/new").buildUpon()
                        .appendQueryParameter("title", title)
                        .appendQueryParameter("body", body)
                        .build().toString()
                    onDeleteScene(currentScene, true)
                    runCatching { uriHandler.openUri(url) }
                }) { Text("Usuń i zgłoś") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { askReport = false; onDeleteScene(currentScene, false) }) { Text("Tylko usuń") }
                    TextButton(onClick = { askReport = false }) { Text("Anuluj") }
                }
            },
        )
    }
}

@Composable
private fun GenerationProgressBox(progress: CityGenerationProgress, onCancel: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (progress.running) {
            val fraction = if (progress.total > 0) (progress.done.toFloat() / progress.total).coerceIn(0f, 1f) else null
            if (fraction != null) {
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val sceneName = progress.currentSceneKey?.let { BackgroundScene.fromKey(it)?.let(::sceneLabel) }
                val text = buildString {
                    append("Generowanie: ${progress.done}/${progress.total}")
                    if (sceneName != null) append(" · $sceneName")
                }
                Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text("Anuluj") }
            }
        } else if (progress.error != null) {
            Text(progress.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        } else if (progress.finished && progress.total > 0) {
            Text("Ukończono: ${progress.done}/${progress.total} scen.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SceneTile(
    scene: BackgroundScene,
    file: File?,
    revision: Long,
    canRegenerate: Boolean,
    onOpenPreview: () -> Unit,
    onRegenerate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val thumb = file?.let { rememberDecodedThumb(it, maxSidePx = 220, revision = revision) }
    Column(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (thumb != null) {
            Image(
                bitmap = thumb,
                contentDescription = sceneLabel(scene),
                contentScale = ContentScale.Crop,
                alignment = Alignment.BottomCenter,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenPreview),
            )
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow),
                contentAlignment = Alignment.Center,
            ) {
                Text("Brak", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(sceneLabel(scene), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        TextButton(
            enabled = canRegenerate,
            onClick = onRegenerate,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
            modifier = Modifier.height(32.dp),
        ) {
            Text(if (file != null) "Wygeneruj ponownie" else "Wygeneruj", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun rememberDecodedThumb(file: File, maxSidePx: Int, revision: Long): ImageBitmap? {
    val path = file.absolutePath
    val stamp = file.lastModified()
    val state = produceState<ImageBitmap?>(initialValue = null, path, stamp, revision, maxSidePx) {
        value = withContext(Dispatchers.IO) { decodeThumb(file, maxSidePx) }
    }
    return state.value
}

private fun decodeThumb(file: File, maxSidePx: Int): ImageBitmap? = runCatching {
    if (!file.isFile || file.length() == 0L) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxSidePx && bounds.outHeight / (sample * 2) >= maxSidePx) {
        sample *= 2
    }
    BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}.getOrNull()

private suspend fun importZipFromUri(
    context: Context,
    archive: CityBackgroundArchive,
    city: SavedCity,
    style: String,
    uri: Uri,
): String {
    val result = runCatching {
        withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { input ->
                archive.importZip(CityBackgroundStore.storageKey(city), city.name, style, input)
            } ?: CityBackgroundImportResult.Rejected("Nie można otworzyć wybranego pliku.")
        }
    }.getOrElse { CityBackgroundImportResult.Rejected("Błąd odczytu pliku: ${it.message}") }
    return when (result) {
        is CityBackgroundImportResult.Imported -> {
            val wideNote = if (result.generatedWideCount > 0) " (wygenerowano ${result.generatedWideCount} kadrów widżetu)" else ""
            "Zaimportowano ${result.scenesCount} scen dla miasta ${city.name}$wideNote."
        }
        is CityBackgroundImportResult.Rejected -> result.reason
    }
}

private suspend fun exportZipToUri(
    context: Context,
    archive: CityBackgroundArchive,
    cityId: String,
    style: String,
    uri: Uri,
): String = runCatching {
    val count = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
            archive.exportZip(cityId, style, out)
        } ?: error("Nie można otworzyć pliku do zapisu")
    }
    "Wyeksportowano $count scen do archiwum ZIP."
}.getOrElse { "Nie udało się wyeksportować paczki: ${it.message}" }

internal fun sceneLabel(scene: BackgroundScene): String {
    val weather = when (scene.category) {
        WeatherIconCategory.CLEAR -> "Bezchmurnie"
        WeatherIconCategory.PARTLY_CLOUDY -> "Częściowo pochmurno"
        WeatherIconCategory.OVERCAST -> "Pochmurno"
        WeatherIconCategory.FOG -> "Mgła"
        WeatherIconCategory.DRIZZLE -> "Mżawka"
        WeatherIconCategory.RAIN -> "Deszcz"
        WeatherIconCategory.FREEZING_PRECIP -> "Marznący opad"
        WeatherIconCategory.SNOW -> "Śnieg"
        WeatherIconCategory.THUNDERSTORM -> "Burza"
        WeatherIconCategory.UNKNOWN -> "Pochmurno"
    }
    return "$weather (${if (scene.isDay) "dzień" else "noc"})"
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.forLanguageTag("pl"), "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}
