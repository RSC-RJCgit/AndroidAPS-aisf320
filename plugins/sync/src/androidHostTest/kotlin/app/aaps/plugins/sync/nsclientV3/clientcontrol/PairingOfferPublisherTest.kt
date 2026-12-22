package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.treatment.CreateUpdateResponse
import app.aaps.core.nssdk.localmodel.devicestatus.NSDeviceStatus
import app.aaps.plugins.sync.nsclientV3.BgSiteWriteGuard
import app.aaps.plugins.sync.nsclientV3.LooperEvidence
import app.aaps.plugins.sync.nsclientV3.MainSiteUploadBlock
import app.aaps.plugins.sync.nsclientV3.RealLooperWatch
import app.aaps.plugins.sync.nsclientV3.NSClientV3Plugin
import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

internal class PairingOfferPublisherTest {

    @Mock private lateinit var nsClientV3Plugin: NSClientV3Plugin
    @Mock private lateinit var nsAndroidClient: NSAndroidClient
    @Mock private lateinit var nsClientRepository: NSClientRepository
    @Mock private lateinit var aapsLogger: AAPSLogger

    private lateinit var sut: PairingOfferPublisher

    private val deleteOk = CreateUpdateResponse(response = 200, identifier = null, isDeduplication = false, deduplicatedIdentifier = null, lastModified = null, errorResponse = null)

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        whenever(nsClientV3Plugin.nsAndroidClient).thenReturn(nsAndroidClient)
        sut = PairingOfferPublisher({ nsClientV3Plugin }, nsClientRepository, aapsLogger)
    }

    /**
     * The offer doc holds the AES-GCM-wrapped pairing secret, so cleanup must be a PERMANENT
     * delete — a soft delete would leave the wrapped payload in a tombstone and keep the PIN
     * brute-force window open. Guards against a future revert to the plain (soft) delete.
     */
    @Test
    fun glucoseExceptionKeepsOtherWritesBlocked() = runTest {
        val guarded = BgSiteWriteGuard(nsAndroidClient, allowGlucose = { true }) { true }
        val glucose = org.mockito.kotlin.mock<app.aaps.core.nssdk.localmodel.entry.NSSgvV3>()
        whenever(nsAndroidClient.createSgv(glucose)).thenReturn(deleteOk)
        guarded.createSgv(glucose)
        verify(nsAndroidClient).createSgv(glucose)
        val treatment = org.mockito.kotlin.mock<app.aaps.core.nssdk.localmodel.treatment.NSBolus>()
        assertTrue(runCatching { guarded.createTreatment(treatment) }.exceptionOrNull() is IOException)
        verify(nsAndroidClient, never()).createTreatment(any())
    }

    @Test
    fun deleteOfferUsesPermanentDeleteNotSoftDelete() = runTest {
        val clientId = "abc-123"
        val identifier = "${ClientControlPublisher.IDENTIFIER_OFFER_PREFIX}$clientId"
        whenever(nsAndroidClient.deleteSettingsPermanent(identifier)).thenReturn(deleteOk)

        sut.deleteOffer(clientId)

        verify(nsAndroidClient).deleteSettingsPermanent(identifier)
        verify(nsAndroidClient, never()).deleteSettings(any())
    }

    /** Documented non-throwing contract: a delete IOException is logged, never propagated. */
    @Test
    fun deleteOfferSwallowsIoExceptionAndLogs() = runTest {
        val clientId = "abc-123"
        val identifier = "${ClientControlPublisher.IDENTIFIER_OFFER_PREFIX}$clientId"
        whenever(nsAndroidClient.deleteSettingsPermanent(identifier)).thenAnswer { throw IOException("boom") }

        sut.deleteOffer(clientId) // must not throw

        verify(aapsLogger).error(eq(LTag.NSCLIENT), argThat<String> { contains("delete failed") })
    }

    @Test
    fun blockedPairingWritesDoNotReachNightscout() = runTest {
        val guarded = BgSiteWriteGuard(nsAndroidClient) { true }
        whenever(nsClientV3Plugin.nsAndroidClient).thenReturn(guarded)
        val failure = runCatching { guarded.updateSettings("test", buildJsonObject {}) }.exceptionOrNull()
        assertTrue(failure is IOException)
        assertFalse(sut.cleanUpClient("test"))
        sut.deleteOffer("test")
        sut.deleteKeyExchange("test")
        verify(nsAndroidClient, never()).updateSettings(any(), any())
        verify(nsAndroidClient, never()).deleteSettingsPermanent(any())
    }

    @Test
    fun cleanupAcceptsMissingDocumentsButReportsDeniedDeletes() = runTest {
        whenever(nsAndroidClient.deleteSettingsPermanent(any())).thenReturn(
            CreateUpdateResponse(404, null), deleteOk, CreateUpdateResponse(403, null), deleteOk
        )
        assertTrue(sut.cleanUpClient("gone"))
        assertFalse(sut.cleanUpClient("denied"))
        verify(nsAndroidClient).deleteSettingsPermanent("${ClientControlPublisher.IDENTIFIER_KEY_PREFIX}denied")
    }

    @Test
    fun pairingCleanupRequiresSuccessfulCheckAndRechecksAfterPumpRecordsRemoved() = runTest {
        val watch = RealLooperWatch()
        val guarded = BgSiteWriteGuard(nsAndroidClient) { watch.block != null }
        whenever(nsClientV3Plugin.nsAndroidClient).thenReturn(guarded)
        whenever(nsAndroidClient.deleteSettingsPermanent(any())).thenReturn(deleteOk)
        assertFalse(sut.cleanUpClient("test"))
        val now = 100_000_000L
        val hit = LooperEvidence(now, "loop://other", "pump")
        watch.refresh(now, 500, { emptyList() }, { null })
        assertTrue(sut.cleanUpClient("test"))
        watch.observe(hit)
        assertFalse(sut.cleanUpClient("test"))
        var reads = 0
        watch.refresh(now, 500, { reads++; emptyList() }, { null })
        assertTrue(reads == 2)
        assertTrue(sut.cleanUpClient("test"))
    }

    @Test
    fun pumpOnLaterPageAndConcurrentPumpUpdateBlockWrites() = runTest {
        val watch = RealLooperWatch()
        val now = 100_000_000L
        val hit = LooperEvidence(now, "loop://other", "pump")
        val pages = listOf(emptyList(), listOf(NSDeviceStatus(srvModified = now - 1)), listOf(NSDeviceStatus(device = hit.device)))
        val iterator = pages.iterator()
        watch.refresh(now, 1, { iterator.next() }, { page -> hit.takeIf { page.any { it.device == hit.device } } })
        assertTrue(watch.block == MainSiteUploadBlock.REAL_LOOPER)
        watch.refresh(now, 500, { watch.observe(hit); emptyList() }, { null })
        assertTrue(watch.block == MainSiteUploadBlock.REAL_LOOPER)
    }

    @Test
    fun failedOrIncompleteCheckKeepsWritesBlocked() = runTest {
        val watch = RealLooperWatch()
        val now = 100_000_000L
        watch.refresh(now, 500, { emptyList() }, { null })
        assertTrue(runCatching { watch.refresh(now, 500, { throw IOException("offline") }, { null }) }.isFailure)
        assertTrue(watch.block == MainSiteUploadBlock.NOT_CHECKED)
        assertTrue(runCatching { watch.refresh(now, 1, { listOf(NSDeviceStatus()) }, { null }) }.isFailure)
        assertTrue(watch.block == MainSiteUploadBlock.NOT_CHECKED)
    }
}
