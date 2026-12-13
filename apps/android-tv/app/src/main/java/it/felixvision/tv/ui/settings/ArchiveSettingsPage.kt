package it.felixvision.tv.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import it.felixvision.tv.ui.components.QuickLockDialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import it.felixvision.tv.data.archive.Archive
import it.felixvision.tv.data.archive.ArchiveAddresses
import it.felixvision.tv.data.archive.ArchiveAddressResult
import it.felixvision.tv.data.archive.Archives
import it.felixvision.tv.data.archive.DavProbeResult
import it.felixvision.tv.data.archive.DavReader
import it.felixvision.tv.ui.components.FvpCheckboxButton
import it.felixvision.tv.ui.components.FvpErrorText
import it.felixvision.tv.ui.components.FvpPasswordField
import it.felixvision.tv.ui.components.FvpPrimaryButton
import it.felixvision.tv.ui.components.FvpSecondaryButton
import it.felixvision.tv.ui.components.FvpTextField
import it.felixvision.tv.ui.components.UiScale
import it.felixvision.tv.ui.components.fvpGlassPanel
import it.felixvision.tv.ui.theme.FvpColors
import it.felixvision.tv.ui.theme.settingsRowSpacing
import it.felixvision.tv.ui.theme.settingsRowText
import it.felixvision.tv.ui.theme.settingsSectionPadding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Tag di test della pagina Archivio. */
const val SETTINGS_PAGE_ARCHIVE_TAG = "settings_page_archive"
const val SETTINGS_ARCHIVE_LIST_TAG = "settings_archive_list"
const val SETTINGS_ARCHIVE_FORM_TAG = "settings_archive_form"
const val SETTINGS_ARCHIVE_ADD_TAG = "settings_archive_add"
const val SETTINGS_ARCHIVE_SAVE_TAG = "settings_archive_save"
const val SETTINGS_ARCHIVE_TEST_TAG = "settings_archive_test"
const val SETTINGS_ARCHIVE_CANCEL_TAG = "settings_archive_cancel"
const val SETTINGS_ARCHIVE_RESULT_TAG = "settings_archive_test_result"
const val SETTINGS_ARCHIVE_LIMIT_TAG = "settings_archive_limit"
const val SETTINGS_ARCHIVE_CONFIRM_TAG = "settings_archive_remove_confirm"

/** Tag dei campi del modulo. */
const val SETTINGS_ARCHIVE_NAME_TAG = "settings_archive_name"
const val SETTINGS_ARCHIVE_URL_TAG = "settings_archive_url"
const val SETTINGS_ARCHIVE_USER_TAG = "settings_archive_user"
const val SETTINGS_ARCHIVE_PASSWORD_TAG = "settings_archive_password"

/** Etichette dei campi e dei pulsanti. */
const val SETTINGS_ARCHIVE_NAME_LABEL = "Nome"
const val SETTINGS_ARCHIVE_URL_LABEL = "Indirizzo"
const val SETTINGS_ARCHIVE_USER_LABEL = "Utente"
const val SETTINGS_ARCHIVE_PASSWORD_LABEL = "Password"
const val SETTINGS_ARCHIVE_ADD_LABEL = "Aggiungi archivio"
const val SETTINGS_ARCHIVE_SAVE_LABEL = "Salva"
const val SETTINGS_ARCHIVE_TEST_LABEL = "Prova connessione"
const val SETTINGS_ARCHIVE_CANCEL_LABEL = "Annulla"
const val SETTINGS_ARCHIVE_REMOVE_LABEL = "Rimuovi"
const val SETTINGS_ARCHIVE_EDIT_LABEL = "Modifica"
const val SETTINGS_ARCHIVE_TOGGLE_LABEL = "Mostra"

/** Esiti di "Prova connessione", già leggibili. */
const val SETTINGS_ARCHIVE_TEST_OK = "Connessione riuscita"
const val SETTINGS_ARCHIVE_TEST_UNAUTHORIZED = "Credenziali non valide"
const val SETTINGS_ARCHIVE_TEST_NOT_FOUND = "Indirizzo non trovato"
const val SETTINGS_ARCHIVE_TEST_TIMEOUT = "Il server non ha risposto in tempo"
const val SETTINGS_ARCHIVE_TEST_NO_NETWORK = "Nessuna connessione di rete"
const val SETTINGS_ARCHIVE_TEST_NOT_ALLOWED = "Indirizzo non consentito"
const val SETTINGS_ARCHIVE_TEST_ERROR = "Il server ha risposto con un errore"

/** Testo del modulo quando i tre posti sono occupati. */
const val SETTINGS_ARCHIVE_LIMIT_MESSAGE = "Hai già tre archivi: rimuovine uno per aggiungerne un altro"

/** Tag della riga di un archivio: `settings_archive_row_<id>`. */
fun settingsArchiveRowTag(id: String): String = "settings_archive_row_$id"

/** Tag dell'interruttore "Mostra" di [id]. */
fun settingsArchiveToggleTag(id: String): String = "settings_archive_toggle_$id"

/** Tag del pulsante "Rimuovi" di [id]. */
fun settingsArchiveRemoveTag(id: String): String = "settings_archive_remove_$id"

/** Tag del pulsante "Modifica" di [id]. */
fun settingsArchiveEditTag(id: String): String = "settings_archive_edit_$id"

/** Modulo in corso di modifica: nuovo archivio oppure uno esistente. */
private data class ArchiveForm(val id: String?)

/**
 * Pagina **Impostazioni › Archivio**: elenco degli archivi configurati (al
 * massimo tre) con il loro interruttore "Mostra", il modulo per aggiungerne o
 * modificarne uno e il pulsante "Rimuovi" con conferma.
 *
 * Tutti i campi si digitano con il telecomando e la **tastiera di sistema**;
 * la password è mascherata (campo sicuro, oscurato). L'indirizzo viene validato
 * prima di uscire da questa pagina: solo `https://`, oppure `http://` per
 * indirizzi di rete privata, con il motivo scritto sotto il campo.
 *
 * "Prova connessione" fa un `PROPFIND` sulla radice e riporta l'esito in
 * italiano: ok, credenziali non valide, indirizzo non trovato, timeout,
 * indirizzo non consentito, rete assente.
 *
 * L'inserimento dal telefono arriverà in una PR successiva: qui non c'è relay e
 * non si tocca l'abbinamento.
 */
@Composable
internal fun SettingsArchivePage(
    archives: List<Archive>,
    dav: DavReader,
    scale: UiScale,
    modifier: Modifier = Modifier,
    scope: CoroutineScope,
    onSave: (Archive) -> Unit = {},
    onRemove: (Archive) -> Unit = {},
    onToggle: (Archive, Boolean) -> Unit = { _, _ -> },
) {
    var form by remember { mutableStateOf<ArchiveForm?>(null) }
    var pendingRemove by remember { mutableStateOf<Archive?>(null) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var resultIsError by remember { mutableStateOf(false) }
    var fieldError by remember { mutableStateOf<String?>(null) }

    val nameState = rememberTextFieldState()
    val urlState = rememberTextFieldState()
    val userState = rememberTextFieldState()
    val passwordState = rememberTextFieldState()

    val entryFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { entryFocus.requestFocus() }
    }

    fun resetForm() {
        form = null
        result = null
        resultIsError = false
        fieldError = null
        nameState.setTextAndPlaceCursorAtEnd("")
        urlState.setTextAndPlaceCursorAtEnd("")
        userState.setTextAndPlaceCursorAtEnd("")
        passwordState.setTextAndPlaceCursorAtEnd("")
    }

    fun startAdd() {
        resetForm()
        form = ArchiveForm(id = null)
    }

    fun startEdit(archive: Archive) {
        resetForm()
        form = ArchiveForm(id = archive.id)
        nameState.setTextAndPlaceCursorAtEnd(archive.name)
        urlState.setTextAndPlaceCursorAtEnd(archive.url)
        userState.setTextAndPlaceCursorAtEnd(archive.username)
        passwordState.setTextAndPlaceCursorAtEnd(archive.password)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .onPreviewKeyEvent { event ->
                if (pendingRemove == null || event.key != Key.Back) return@onPreviewKeyEvent false
                when (event.type) {
                    KeyEventType.KeyDown -> true
                    KeyEventType.KeyUp -> {
                        pendingRemove = null
                        true
                    }
                    else -> false
                }
            },
        horizontalArrangement = Arrangement.spacedBy(scale.dp(16f)),
    ) {
        // --- Elenco degli archivi -------------------------------------------
        Column(
            modifier = Modifier
                .weight(0.9f)
                .fvpGlassPanel(scale, 14f)
                .padding(scale.settingsSectionPadding)
                .testTag(SETTINGS_ARCHIVE_LIST_TAG),
            verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
        ) {
            Text(
                text = SETTINGS_ARCHIVE_TITLE,
                color = FvpColors.TextPrimary,
                fontSize = scale.sp(16f),
                fontWeight = FontWeight.SemiBold,
            )
            if (archives.isEmpty()) {
                Text(
                    text = "Nessun archivio configurato",
                    color = FvpColors.TextSecondary,
                    fontSize = scale.settingsRowText,
                )
            }
            archives.forEachIndexed { index, archive ->
                val rowFocus = remember(archive.id) { FocusRequester() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (index == 0) Modifier.focusRequester(entryFocus) else Modifier.focusRequester(rowFocus))
                        .testTag(settingsArchiveRowTag(archive.id)),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(scale.dp(2f))) {
                        Text(
                            text = Archives.displayName(archive),
                            color = FvpColors.TextPrimary,
                            fontSize = scale.settingsRowText,
                        )
                        // Del server si mostra solo l'host: il percorso e le
                        // credenziali restano fuori dallo schermo.
                        Text(
                            text = ArchiveAddresses.hostOf(archive.url).orEmpty(),
                            color = FvpColors.TextSecondary,
                            fontSize = scale.settingsRowText,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(scale.dp(8f))) {
                        FvpCheckboxButton(
                            text = SETTINGS_ARCHIVE_TOGGLE_LABEL,
                            checked = archive.enabled,
                            onCheckedChange = { enabled -> onToggle(archive, enabled) },
                            scale = scale,
                            modifier = Modifier.testTag(settingsArchiveToggleTag(archive.id)),
                        )
                        FvpSecondaryButton(
                            text = SETTINGS_ARCHIVE_EDIT_LABEL,
                            onClick = { startEdit(archive) },
                            scale = scale,
                            modifier = Modifier.testTag(settingsArchiveEditTag(archive.id)),
                        )
                        FvpSecondaryButton(
                            text = SETTINGS_ARCHIVE_REMOVE_LABEL,
                            onClick = { pendingRemove = archive },
                            scale = scale,
                            modifier = Modifier.testTag(settingsArchiveRemoveTag(archive.id)),
                        )
                    }
                }
            }
            if (Archives.canAdd(archives)) {
                FvpPrimaryButton(
                    text = SETTINGS_ARCHIVE_ADD_LABEL,
                    onClick = { startAdd() },
                    scale = scale,
                    modifier = Modifier.testTag(SETTINGS_ARCHIVE_ADD_TAG),
                )
            } else {
                Text(
                    text = SETTINGS_ARCHIVE_LIMIT_MESSAGE,
                    color = FvpColors.TextSecondary,
                    fontSize = scale.settingsRowText,
                    modifier = Modifier.testTag(SETTINGS_ARCHIVE_LIMIT_TAG),
                )
            }
        }

        // --- Modulo -----------------------------------------------------------
        Column(
            modifier = Modifier
                .weight(1.1f)
                .fvpGlassPanel(scale, 14f)
                .padding(scale.settingsSectionPadding)
                .testTag(SETTINGS_ARCHIVE_FORM_TAG),
            verticalArrangement = Arrangement.spacedBy(scale.settingsRowSpacing),
        ) {
            Text(
                text = form?.let { if (it.id == null) "Nuovo archivio" else "Modifica archivio" }
                    ?: "Nuovo archivio",
                color = FvpColors.TextPrimary,
                fontSize = scale.sp(16f),
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "Solo https://. http:// è ammesso per gli indirizzi di rete " +
                    "privata (192.168.x.x, 10.x.x.x, 172.16-31.x.x).",
                color = FvpColors.TextSecondary,
                fontSize = scale.settingsRowText,
            )
            FvpTextField(
                label = SETTINGS_ARCHIVE_NAME_LABEL,
                state = nameState,
                placeholder = "NAS di casa",
                scale = scale,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                openKeyboardOnOk = true,
                fieldTag = SETTINGS_ARCHIVE_NAME_TAG,
            )
            FvpTextField(
                label = SETTINGS_ARCHIVE_URL_LABEL,
                state = urlState,
                placeholder = "https://dav.esempio.test",
                scale = scale,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                openKeyboardOnOk = true,
                fieldTag = SETTINGS_ARCHIVE_URL_TAG,
            )
            FvpTextField(
                label = SETTINGS_ARCHIVE_USER_LABEL,
                state = userState,
                placeholder = "utente",
                scale = scale,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                openKeyboardOnOk = true,
                fieldTag = SETTINGS_ARCHIVE_USER_TAG,
            )
            // Password mascherata: campo sicuro, oscurato, mai stampato.
            FvpPasswordField(
                label = SETTINGS_ARCHIVE_PASSWORD_LABEL,
                state = passwordState,
                placeholder = "password",
                visible = false,
                scale = scale,
                imeAction = ImeAction.Done,
                openKeyboardOnOk = true,
                fieldTag = SETTINGS_ARCHIVE_PASSWORD_TAG,
            )

            fieldError?.let { message ->
                FvpErrorText(message = message, scale = scale)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(scale.dp(8f))) {
                FvpPrimaryButton(
                    text = SETTINGS_ARCHIVE_TEST_LABEL,
                    onClick = {
                        val address = ArchiveAddresses.validate(urlState.text.toString())
                        if (address !is ArchiveAddressResult.Valid) {
                            fieldError = (address as? ArchiveAddressResult.Rejected)?.reason
                            result = null
                            return@FvpPrimaryButton
                        }
                        fieldError = null
                        testing = true
                        result = null
                        val credentials = it.felixvision.tv.data.archive.ArchiveCredentials(
                            username = userState.text.toString().trim(),
                            password = passwordState.text.toString(),
                        )
                        scope.launch {
                            val outcome = dav.probeRoot(address.url, credentials)
                            testing = false
                            val (message, isError) = probeMessage(outcome)
                            result = message
                            resultIsError = isError
                        }
                    },
                    scale = scale,
                    enabled = !testing,
                    modifier = Modifier.testTag(SETTINGS_ARCHIVE_TEST_TAG),
                )
                FvpPrimaryButton(
                    text = form?.let { if (it.id == null) SETTINGS_ARCHIVE_SAVE_LABEL else "Salva modifiche" }
                        ?: SETTINGS_ARCHIVE_SAVE_LABEL,
                    onClick = {
                        val address = ArchiveAddresses.validate(urlState.text.toString())
                        if (address !is ArchiveAddressResult.Valid) {
                            fieldError = (address as? ArchiveAddressResult.Rejected)?.reason
                            return@FvpPrimaryButton
                        }
                        val existing = form
                        if (existing == null && !Archives.canAdd(archives)) {
                            fieldError = SETTINGS_ARCHIVE_LIMIT_MESSAGE
                            return@FvpPrimaryButton
                        }
                        fieldError = null
                        val archive = Archive(
                            id = existing?.id ?: Archives.newId(archives),
                            name = nameState.text.toString().trim(),
                            url = address.url,
                            username = userState.text.toString().trim(),
                            password = passwordState.text.toString(),
                            enabled = existing?.id?.let { id -> archives.firstOrNull { it.id == id }?.enabled }
                                ?: true,
                        )
                        onSave(archive)
                        resetForm()
                    },
                    scale = scale,
                    modifier = Modifier.testTag(SETTINGS_ARCHIVE_SAVE_TAG),
                )
                FvpSecondaryButton(
                    text = SETTINGS_ARCHIVE_CANCEL_LABEL,
                    onClick = { resetForm() },
                    scale = scale,
                    modifier = Modifier.testTag(SETTINGS_ARCHIVE_CANCEL_TAG),
                )
            }

            result?.let { message ->
                // Lo stato dell'esito usa gli stessi colori delle altre pagine:
                // rosso con l'errore, testo secondario quando va bene.
                Text(
                    text = message,
                    color = if (resultIsError) FvpColors.Error else FvpColors.Green,
                    fontSize = scale.sp(14f),
                    modifier = Modifier.testTag(SETTINGS_ARCHIVE_RESULT_TAG),
                )
            }
        }
    }

    // Conferma di rimozione: mai una cancellazione senza una seconda risposta.
    pendingRemove?.let { archive ->
        QuickLockDialog(
            onDismissRequest = { pendingRemove = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            BackHandler { pendingRemove = null }
            Column(
                modifier = Modifier
                    .fvpGlassPanel(scale, 14f)
                    .padding(scale.dp(20f))
                    .testTag(SETTINGS_ARCHIVE_CONFIRM_TAG),
                verticalArrangement = Arrangement.spacedBy(scale.dp(12f)),
            ) {
                Text(
                    text = "Rimuovere l'archivio «${Archives.displayName(archive)}»?",
                    color = FvpColors.TextPrimary,
                    fontSize = scale.sp(16f),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "I dati dell'archivio salvati su questa TV vengono cancellati.",
                    color = FvpColors.TextSecondary,
                    fontSize = scale.settingsRowText,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(scale.dp(8f))) {
                    FvpSecondaryButton(
                        text = SETTINGS_ARCHIVE_CANCEL_LABEL,
                        onClick = { pendingRemove = null },
                        scale = scale,
                    )
                    FvpPrimaryButton(
                        text = SETTINGS_ARCHIVE_REMOVE_LABEL,
                        onClick = {
                            onRemove(archive)
                            pendingRemove = null
                        },
                        scale = scale,
                    )
                }
            }
        }
    }
}

/** Messaggio e gravità dell'esito di "Prova connessione". */
internal fun probeMessage(result: DavProbeResult): Pair<String, Boolean> = when (result) {
    is DavProbeResult.Ok -> SETTINGS_ARCHIVE_TEST_OK to false
    is DavProbeResult.Failure -> when (result.error) {
        it.felixvision.tv.data.archive.ArchiveError.UNAUTHORIZED ->
            SETTINGS_ARCHIVE_TEST_UNAUTHORIZED to true
        it.felixvision.tv.data.archive.ArchiveError.NOT_FOUND ->
            SETTINGS_ARCHIVE_TEST_NOT_FOUND to true
        it.felixvision.tv.data.archive.ArchiveError.TIMEOUT ->
            SETTINGS_ARCHIVE_TEST_TIMEOUT to true
        it.felixvision.tv.data.archive.ArchiveError.NO_NETWORK ->
            SETTINGS_ARCHIVE_TEST_NO_NETWORK to true
        it.felixvision.tv.data.archive.ArchiveError.NOT_ALLOWED ->
            SETTINGS_ARCHIVE_TEST_NOT_ALLOWED to true
        else -> SETTINGS_ARCHIVE_TEST_ERROR to true
    }
}
