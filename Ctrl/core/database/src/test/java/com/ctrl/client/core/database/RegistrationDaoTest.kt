package com.ctrl.client.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RegistrationDaoTest {

    private lateinit var database: CtrlDatabase
    private lateinit var dao: RegistrationDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, CtrlDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.registrationDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `getOrCreateDeviceId generates once and returns same id on subsequent calls`() = runTest {
        assertNull(dao.getLocalDevice())

        val firstId = dao.getOrCreateDeviceId()
        val secondId = dao.getOrCreateDeviceId()

        assertTrue(firstId.isNotBlank())
        assertEquals(firstId, secondId)
        assertEquals(firstId, dao.getLocalDevice()?.deviceId)
    }

    @Test
    fun `savePairing, observePairing, updateHost, and clearPairing lifecycle`() = runTest {
        assertNull(dao.observePairing().first())

        val initial = AdminPairingEntity(
            adminId = "admin-1",
            adminName = "Lab Workstation",
            lastHost = "192.168.1.10",
            port = 8443,
            serviceName = "CodeX-Lab",
            certFingerprint = "a".repeat(64),
            encryptedDeviceSecret = "v1:encrypted",
            pairedAtEpochMs = 1_700_000_000_000L,
        )
        dao.savePairing(initial)

        val observed = dao.observePairing().first()
        assertNotNull(observed)
        assertEquals("192.168.1.10", observed?.lastHost)

        dao.updateHost("192.168.1.42")
        assertEquals("192.168.1.42", dao.getPairing()?.lastHost)
        assertEquals(8443, dao.getPairing()?.port)

        dao.updateEndpoint("10.0.0.5", 9443)
        assertEquals("10.0.0.5", dao.getPairing()?.lastHost)
        assertEquals(9443, dao.getPairing()?.port)

        // Pairing with a new admin replaces the singleton pairing cleanly
        val replacement = initial.copy(adminId = "admin-2", adminName = "Home Desk")
        dao.savePairing(replacement)
        assertEquals("admin-2", dao.observePairing().first()?.adminId)

        dao.clearPairing()
        assertNull(dao.observePairing().first())
        assertNull(dao.getPairing())
    }
}
