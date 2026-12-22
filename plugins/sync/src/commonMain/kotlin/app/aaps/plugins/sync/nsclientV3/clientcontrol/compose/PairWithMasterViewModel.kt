package app.aaps.plugins.sync.nsclientV3.clientcontrol.compose

import kotlinx.coroutines.flow.first
import app.aaps.core.keys.BooleanNonKey
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.nssdk.localmodel.clientcontrol.MasterPairing
import app.aaps.core.nssdk.localmodel.clientcontrol.PairingPayload
import app.aaps.plugins.sync.nsclientV3.clientcontrol.ClientControlPublisher
import app.aaps.plugins.sync.nsclientV3.clientcontrol.ClientPairingRepository
import app.aaps.plugins.sync.nsclientV3.clientcontrol.PairingOfferFetcher
import app.aaps.plugins.sync.nsclientV3.clientcontrol.takeInstanceNameFromMaster
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
@ViewModelKey
@Stable
@Inject
class PairWithMasterViewModel(
    private val repository: ClientPairingRepository,
    private val publisher: ClientControlPublisher,
    private val fetcher: PairingOfferFetcher,
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    nsClient: NsClient
) : ViewModel() {

    /** This phone's role on the master, shown on the paired screen. */
    val clientRole: StateFlow<ClientRole> = nsClient.clientRole

    // Starts in Fetching rather than being decided here: currentPairing() suspends now, because it
    // takes the repository mutex across three preference reads. Defaulting to PinEntry instead
    // would tell an already-paired user to type a PIN for the moment before the answer arrives.
    // Fetching already has a renderer, so this needs nothing from the screen.
    private val _state = MutableStateFlow<UiState>(UiState.Fetching)
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val pairing = repository.currentPairing()
            if (pairing == null) _state.value = UiState.PinEntry else showStored(pairing)
        }
    }

    /**
     * User submitted a PIN from the entry screen. Looks up matching offers on NS, attempts to
     * unwrap each with the typed PIN, and advances to [UiState.Confirming] on first success.
     *
     * Idempotent: ignored unless the screen is in [UiState.PinEntry] (re-tap on a slow network).
     * Distinguishes WrongPin / OfferExpired / NetworkUnavailable so the UI can offer a useful
     * retry path instead of a generic failure.
     */
    fun onPinEntered(pin: String) {
        if (_state.value !is UiState.PinEntry) return
        _state.value = UiState.Fetching
        viewModelScope.launch {
            when (val result = fetcher.findOfferForPin(pin)) {
                is PairingOfferFetcher.Result.Success   -> {
                    val payload = result.payload
                    if (payload.expiresAt > 0L && payload.expiresAt < dateUtil.now())
                        _state.value = UiState.Error(ErrorReason.OfferExpired)
                    else
                        _state.value = UiState.Confirming(payload)
                }

                PairingOfferFetcher.Result.NoMatch      -> _state.value = UiState.Error(ErrorReason.WrongPin)
                // Multiple offers decrypted with the same PIN — refuse to pick one; the user must
                // ask the master to regenerate. Pairing to the first one would be a silent attack.
                PairingOfferFetcher.Result.Ambiguous    -> _state.value = UiState.Error(ErrorReason.AmbiguousPin)
                PairingOfferFetcher.Result.NotAvailable -> _state.value = UiState.Error(ErrorReason.NetworkUnavailable)
            }
        }
    }

    // Local storage and an HTTP 200 are not acceptance by the master.
    private suspend fun showStored(pairing: MasterPairing) {
        if (repository.awaitingConfirmation()) waitForMaster(pairing.clientId)
        else _state.value = UiState.AlreadyPaired(pairing)
    }

    private suspend fun waitForMaster(id: String) {
        _state.value = UiState.Waiting
        preferences.observe(BooleanNonKey.NsClientControlAwaitingConfirmation).first { !it }
        if (_state.value == UiState.Waiting && repository.currentPairing()?.clientId == id &&
            preferences.get(BooleanNonKey.NsClientControlSecretReplaced)
        ) _state.value = UiState.Success
    }

    fun confirmPair() {
        val payload = (_state.value as? UiState.Confirming)?.payload ?: return
        if (payload.expiresAt > 0 && payload.expiresAt <= dateUtil.now()) {
            _state.value = UiState.Error(ErrorReason.OfferExpired)
            return
        }
        _state.value = UiState.Sending
        viewModelScope.launch {
            // A pairing that cannot keep its secret is not a pairing: the repository stored nothing,
            // so stop here instead of showing Success and leaving the user with a client the master
            // never hears from.
            if (!repository.pair(payload, dateUtil.now())) {
                _state.value = UiState.Error(ErrorReason.SecretStoreFailed)
                return@launch
            }
            preferences.takeInstanceNameFromMaster(payload.name)
            // With a key exchange: the master answers with the secret that replaces the one from the PIN offer.
            publisher.publishHello()
            waitForMaster(payload.clientId)
        }
    }

    /**
     * Shows the pairing made meanwhile somewhere else: from this screen the user can open the QR code scanner, which
     * pairs the phone when the code carries a pairing.
     */
    fun refreshPairing() {
        if (_state.value != UiState.PinEntry) return
        viewModelScope.launch {
            val pairing = repository.currentPairing() ?: return@launch
            if (_state.value == UiState.PinEntry) showStored(pairing)
        }
    }

    /** User cancelled the confirmation dialog. */
    fun cancelConfirmation() {
        if (_state.value is UiState.Confirming) _state.value = UiState.PinEntry
    }

    /** User taps "Try again" on an error state. */
    fun resumePinEntry() {
        _state.value = UiState.PinEntry
    }

    /** Wipes the existing pairing and returns the user to the entry screen. */
    fun unpair() {
        viewModelScope.launch {
            repository.unpair()
            _state.value = UiState.PinEntry
        }
    }

    sealed class UiState {
        data object PinEntry : UiState()
        data object Fetching : UiState()
        data class Confirming(val payload: PairingPayload) : UiState()
        data object Sending : UiState()
        data object Waiting : UiState()
        data object Success : UiState()
        data class Error(val reason: ErrorReason) : UiState()
        data class AlreadyPaired(val pairing: MasterPairing) : UiState()
    }

    enum class ErrorReason { WrongPin, AmbiguousPin, OfferExpired, NetworkUnavailable, SecretStoreFailed }
}
