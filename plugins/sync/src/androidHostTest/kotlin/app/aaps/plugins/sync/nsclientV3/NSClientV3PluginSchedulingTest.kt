package app.aaps.plugins.sync.nsclientV3

import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.L
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.interfaces.source.NSClientSource
import app.aaps.core.keys.BooleanKey
import app.aaps.plugins.sync.SyncStringsValues
import app.aaps.plugins.sync.nsclientV3.keys.NsclientBooleanKey
import app.aaps.plugins.sync.nsclientV3.ws.NsConnection
import app.aaps.plugins.sync.nsclientV3.ws.NsLoadExecutor
import app.aaps.plugins.sync.nsclientV3.ws.NsLoadStep
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlin.reflect.KClass
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * When a load round is allowed to start, and what happens when one is asked for while another runs.
 *
 * None of this could be tested before: the plugin called `WorkManager.getInstance(context)`
 * statically, so a test could neither see what was enqueued nor pretend a round was already going.
 * With the scheduling behind [NsLoadExecutor] the decisions are visible.
 */
class NSClientV3PluginSchedulingTest : TestBaseWithProfile() {

    /** Real English; the sync owner is not one of the five :shared:tests can see. */
    private val text = generatedTextResolver("sync" to SyncStringsValues::textOf)

    @Mock lateinit var nsLoadExecutor: NsLoadExecutor
    @Mock lateinit var nsConnection: NsConnection
    @Mock lateinit var receiverDelegate: ReceiverDelegate
    @Mock lateinit var dataSyncSelectorV3: DataSyncSelectorV3
    @Mock lateinit var nsClientRepository: NSClientRepository
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var nsClientSource: NSClientSource
    @Mock lateinit var l: L

    private lateinit var sut: NSClientV3Plugin

    /** Backs nsConnection.connected, so a test can take the websocket up and down. */
    private val socketConnected = MutableStateFlow(false)

    @BeforeEach
    fun prepare() {
        whenever(nsLoadExecutor.idle).thenReturn(emptyFlow())
        whenever(nsConnection.connected).thenReturn(socketConnected)
        whenever(receiverDelegate.connectivityStatusFlow)
            .thenReturn(MutableStateFlow(ConnectivityGate.ConnectivityStatus("", allowed = true, connected = true)))
        whenever(receiverDelegate.allowed).thenReturn(true)
        whenever(persistenceLayer.observeChanges(any<KClass<*>>())).thenReturn(emptyFlow())
        whenever(persistenceLayer.observeAnyChange()).thenReturn(emptyFlow())
        sut = NSClientV3Plugin(
            aapsLogger, text, preferences, rxBus,
            receiverDelegate, config, dateUtil, dataSyncSelectorV3, persistenceLayer,
            nsClientSource, mock(), decimalFormatter, l, nsClientRepository, mock(),
            mock(), mock(), mock(), mock(), mock(), mock(), mock(), nsConnection, nsLoadExecutor, mock(), mock(), trioSimulator = mock(), syncChangeNotice = mock()
        )
    }

    /** The round is one chain under one name, and it ends with the upload step. */
    // The plugin starts a coroutine scope on the IO dispatcher the moment it is constructed, so a
    // plugin built per test keeps background work alive after the test method ends. Mockito then
    // disables the mocks, the leftover coroutine touches one, and the throw lands on whatever test
    // runs next as UncaughtExceptionsBeforeTest. onStop cancels that scope and waits for it.
    @AfterEach
    fun stopPlugin() {
        runBlocking { sut.shutdownForTest() }
    }

    @Test
    fun `a load round runs the whole chain, ending with the upload`() = runTest {
        whenever(nsLoadExecutor.isRunning).thenReturn(false)

        sut.executeLoop("TEST")

        val captor = argumentCaptor<List<NsLoadStep>>()
        verify(nsLoadExecutor).runChain(captor.capture())
        assertThat(captor.firstValue.first()).isEqualTo(NsLoadStep.STATUS)
        assertThat(captor.firstValue.last()).isEqualTo(NsLoadStep.DATA_SYNC)
        assertThat(captor.firstValue).containsNoDuplicates()
    }

    /**
     * A round asked for while one is in flight is queued, not dropped and not run beside it. Two
     * rounds would interleave on the same high-water marks.
     */
    @Test
    fun `a load asked for while a round is running does not start a second one`() = runTest {
        whenever(nsLoadExecutor.isRunning).thenReturn(true)

        sut.executeLoop("TEST")

        verify(nsLoadExecutor, never()).runChain(any())
    }

    @Test
    fun `an upload asked for while a round is running does not start a second one`() = runTest {
        whenever(nsLoadExecutor.isRunning).thenReturn(true)

        sut.executeUpload("TEST")

        verify(nsLoadExecutor, never()).runReplacing(any())
    }

    @Test
    fun `an upload on its own runs only the upload step`() = runTest {
        whenever(nsLoadExecutor.isRunning).thenReturn(false)

        sut.executeUpload("TEST")

        verify(nsLoadExecutor).runReplacing(NsLoadStep.DATA_SYNC)
    }

    /** Paused means nothing is scheduled at all, however the round was triggered. */
    @Test
    fun `nothing is scheduled while the client is paused`() = runTest {
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(true)

        sut.executeLoop("TEST")
        sut.executeUpload("TEST")

        verify(nsLoadExecutor, never()).runChain(any())
        verify(nsLoadExecutor, never()).runReplacing(any())
    }

    /**
     * After the first load, data comes over the websocket while it is up. While it is down (a host whose
     * websocket does not work, or a reconnect), the round polls instead. Needing a websocket alone cannot
     * decide: client control keeps it needed also while it does not work.
     */
    @Test
    fun `after the first load a round runs only while the websocket is down`() = runTest {
        whenever(nsLoadExecutor.isRunning).thenReturn(false)
        // Client control on, so this master needs a websocket.
        whenever(preferences.get(BooleanKey.AllowClientControl)).thenReturn(true)
        whenever(nsConnection.supportsWebsocket).thenReturn(true)
        sut.initialLoadFinished = true

        socketConnected.value = true
        sut.executeLoop("TEST")
        verify(nsLoadExecutor, never()).runChain(any())

        socketConnected.value = false
        sut.executeLoop("TEST")
        verify(nsLoadExecutor).runChain(any())
    }

    /** A master without client control and with another BG source has no websocket: it always polls. */
    @Test
    fun `after the first load a round runs when no websocket is needed`() = runTest {
        whenever(nsLoadExecutor.isRunning).thenReturn(false)
        whenever(preferences.get(BooleanKey.AllowClientControl)).thenReturn(false)
        whenever(nsConnection.supportsWebsocket).thenReturn(true)
        // A socket left connected must not stop the poll.
        socketConnected.value = true
        sut.initialLoadFinished = true

        sut.executeLoop("TEST")

        verify(nsLoadExecutor).runChain(any())
    }

    @Test
    fun `nothing is scheduled while the client is not allowed`() = runTest {
        whenever(receiverDelegate.allowed).thenReturn(false)

        sut.executeLoop("TEST")
        sut.executeUpload("TEST")

        verify(nsLoadExecutor, never()).runChain(any())
        verify(nsLoadExecutor, never()).runReplacing(any())
    }

    /** A dead or paused primary site must not stop the secondary carbs and bolus download. */
    @Test
    fun `secondary treatments are still requested while the client is paused`() = runTest {
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientSecondaryEnabled)).thenReturn(true)

        sut.executeLoop("TEST")

        verify(nsLoadExecutor).enqueueSecondaryTreatments(false)
        verify(nsLoadExecutor, never()).runChain(any())
    }

    private fun connectedPrimaryGlucose() {
        whenever(nsConnection.supportsWebsocket).thenReturn(true)
        whenever(nsClientSource.isEnabled()).thenReturn(true)
        socketConnected.value = true
        sut.initialLoadFinished = true
    }

    private fun glucose(ageMs: Long) = GV(
        timestamp = dateUtil.now() - ageMs, raw = null, value = 100.0,
        trendArrow = TrendArrow.FLAT, noise = null, sourceSensor = SourceSensor.UNKNOWN
    )

    @Test
    fun `stale glucose starts catch-up despite connected websocket`() = runTest {
        connectedPrimaryGlucose()
        val lastGlucose = glucose(321_000L)
        persistenceLayer.stub { onBlocking { getLastGlucoseValue() } doReturn lastGlucose }

        assertThat(sut.pollStaleGlucose()).isTrue()

        verify(nsLoadExecutor).runChain(any())
    }

    @Test
    fun `fresh glucose leaves connected websocket without polling`() = runTest {
        connectedPrimaryGlucose()
        val lastGlucose = glucose(300_000L)
        persistenceLayer.stub { onBlocking { getLastGlucoseValue() } doReturn lastGlucose }

        assertThat(sut.pollStaleGlucose()).isFalse()
        sut.executeLoop("TEST")

        verify(nsLoadExecutor, never()).runChain(any())
    }

    @Test
    fun `missing glucose requests catch-up`() = runTest {
        connectedPrimaryGlucose()
        persistenceLayer.stub { onBlocking { getLastGlucoseValue() } doReturn null }

        assertThat(sut.pollStaleGlucose()).isTrue()

        verify(nsLoadExecutor).runChain(any())
    }

    @Test
    fun `stale catch-up stays queued while another round is running`() = runTest {
        connectedPrimaryGlucose()
        val lastGlucose = glucose(600_000L)
        persistenceLayer.stub { onBlocking { getLastGlucoseValue() } doReturn lastGlucose }
        whenever(nsLoadExecutor.isRunning).thenReturn(true)
        sut.pollStaleGlucose()
        verify(nsLoadExecutor, never()).runChain(any())

        whenever(nsLoadExecutor.isRunning).thenReturn(false)
        sut.executeLoop("PENDING_RERUN")
        verify(nsLoadExecutor).runChain(any())
        // The request is consumed once; unrelated events must not keep bypassing the websocket gate.
        sut.executeLoop("TEST")
        verify(nsLoadExecutor).runChain(any())
    }

    @Test
    fun `stale glucose does not bypass pause`() = runTest {
        connectedPrimaryGlucose()
        val lastGlucose = glucose(600_000L)
        persistenceLayer.stub { onBlocking { getLastGlucoseValue() } doReturn lastGlucose }
        whenever(preferences.get(NsclientBooleanKey.NsPaused)).thenReturn(true)

        sut.pollStaleGlucose()

        verify(nsLoadExecutor, never()).runChain(any())
    }

    @Test
    fun `stale glucose does not bypass connection restrictions`() = runTest {
        connectedPrimaryGlucose()
        val lastGlucose = glucose(600_000L)
        persistenceLayer.stub { onBlocking { getLastGlucoseValue() } doReturn lastGlucose }
        whenever(receiverDelegate.allowed).thenReturn(false)

        sut.pollStaleGlucose()

        verify(nsLoadExecutor, never()).runChain(any())
    }

    @Test
    fun `fallback does not fetch primary glucose when secondary supplies it`() = runTest {
        connectedPrimaryGlucose()
        whenever(preferences.get(BooleanKey.NsClientSecondaryEnabled)).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientBgFromLiveSite)).thenReturn(true)

        assertThat(sut.pollStaleGlucose()).isFalse()

        verify(nsLoadExecutor, never()).runChain(any())
        verify(persistenceLayer, never()).getLastGlucoseValue()
    }

    @Test
    fun `fallback respects disabled Nightscout glucose reception`() = runTest {
        connectedPrimaryGlucose()
        whenever(nsClientSource.isEnabled()).thenReturn(false)

        assertThat(sut.pollStaleGlucose()).isFalse()

        verify(nsLoadExecutor, never()).runChain(any())
    }
}
