package app.aaps.plugins.sync.nsclientV3.clientcontrol

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.nsclient.NSClientRepository
import app.aaps.core.nssdk.interfaces.NSAndroidClient
import app.aaps.core.nssdk.localmodel.treatment.CreateUpdateResponse
import app.aaps.plugins.sync.nsclientV3.BgSiteWriteGuard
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
}
