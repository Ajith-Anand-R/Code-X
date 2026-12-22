package com.codex.admin.core.database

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
class PairedDeviceDaoTest {

    private lateinit var database: CodeXDatabase
    private lateinit var pairedDeviceDao: PairedDeviceDao
    private lateinit var adminAuthDao: AdminAuthDao
    private lateinit var sessionLogDao: SessionLogDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CodeXDatabase::class.java,
        )
            .allowMainThreadQueries()
            .build()
        pairedDeviceDao = database.pairedDeviceDao()
        adminAuthDao = database.adminAuthDao()
        sessionLogDao = database.sessionLogDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `upsert, observeAll, updateLastSeen, and deleteById work on PairedDeviceDao`() = runTest {
        val older = PairedDeviceEntity(
            deviceId = "dev-1",
            deviceName = "Pixel 8",
            model = "Pixel 8",
            encryptedDeviceSecret = "enc-1",
            lastScreenWidth = 1080,
            lastScreenHeight = 2400,
            lastSeenEpochMs = 1000L,
            pairedAtEpochMs = 1000L,
        )
        val newer = PairedDeviceEntity(
            deviceId = "dev-2",
            deviceName = "Galaxy S24",
            model = "SM-S921B",
            encryptedDeviceSecret = "enc-2",
            lastSeenEpochMs = 2000L,
            pairedAtEpochMs = 2000L,
        )

        pairedDeviceDao.upsert(older)
        pairedDeviceDao.upsert(newer)

        val list = pairedDeviceDao.observeAll().first()
        assertEquals(listOf("dev-2", "dev-1"), list.map { it.deviceId })

        pairedDeviceDao.updateLastSeen("dev-1", 5555L)
        pairedDeviceDao.updateScreenResolution("dev-2", 1440, 3120, 6666L)

        val updated1 = pairedDeviceDao.getById("dev-1")
        val updated2 = pairedDeviceDao.getById("dev-2")
        assertNotNull(updated1)
        assertNotNull(updated2)
        assertEquals(5555L, updated1!!.lastSeenEpochMs)
        assertEquals(1440, updated2!!.lastScreenWidth)
        assertEquals(3120, updated2.lastScreenHeight)
        assertEquals(6666L, updated2.lastSeenEpochMs)

        val domain = updated1.toDomain(isOnline = true, isSessionReady = true, isStreaming = false)
        assertTrue(domain.isOnline)
        assertTrue(domain.isSessionReady)
        assertEquals(1080, domain.screenWidth)

        pairedDeviceDao.deleteById("dev-1")
        assertNull(pairedDeviceDao.getById("dev-1"))
        assertEquals(1, pairedDeviceDao.getAll().size)
    }

    @Test
    fun `adminAuthDao stores PIN hash, lockout state, and updates PIN`() = runTest {
        val credential = AdminCredentialEntity(
            adminId = "admin-1",
            adminName = "CodeX",
            pinHashBase64 = "hash-1",
            pinSaltBase64 = "salt-1",
            createdAtEpochMs = 1000L,
            updatedAtEpochMs = 1000L,
        )
        adminAuthDao.upsertCredential(credential)
        assertEquals("hash-1", adminAuthDao.observeCredential().first()?.pinHashBase64)

        adminAuthDao.updateLockoutState(
            failedAttempts = 5,
            lockoutUntilEpochMs = 31000L,
            updatedAtEpochMs = 2000L,
        )
        val locked = adminAuthDao.getCredential()!!
        assertEquals(5, locked.failedAttempts)
        assertEquals(31000L, locked.lockoutUntilEpochMs)

        adminAuthDao.updatePin(
            pinHashBase64 = "hash-2",
            pinSaltBase64 = "salt-2",
            updatedAtEpochMs = 35000L,
        )
        val updated = adminAuthDao.getCredential()!!
        assertEquals("hash-2", updated.pinHashBase64)
        assertEquals(0, updated.failedAttempts)
        assertEquals(0L, updated.lockoutUntilEpochMs)
    }

    @Test
    fun `sessionLogDao inserts, completes, and prunes logs`() = runTest {
        val id1 = sessionLogDao.insert(
            SessionLogEntity(
                deviceId = "dev-1",
                deviceName = "Pixel 8",
                startedAtEpochMs = 1000L,
            ),
        )
        val id2 = sessionLogDao.insert(
            SessionLogEntity(
                deviceId = "dev-1",
                deviceName = "Pixel 8",
                startedAtEpochMs = 5000L,
            ),
        )

        sessionLogDao.completeSession(
            sessionId = id2,
            endedAtEpochMs = 9000L,
            endReason = "Admin disconnected",
            avgBitrateKbps = 2800,
            avgFps = 24,
        )

        val logs = sessionLogDao.observeForDevice("dev-1").first()
        assertEquals(2, logs.size)
        assertEquals(id2, logs.first().id)
        assertEquals("Admin disconnected", logs.first().endReason)
        assertEquals(2800, logs.first().avgBitrateKbps)

        sessionLogDao.pruneOlderThan(2000L)
        val remaining = sessionLogDao.observeRecent().first()
        assertEquals(1, remaining.size)
        assertEquals(id2, remaining.first().id)
        assertTrue(id1 != id2)
    }
}
