package io.celox.pegel.device

import io.celox.pegel.data.RepoFixture
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Every output keeps its own last sound. Field report 2026-12-06: "settings reset, the phone was
 * quieter again" — the four ways Pegel lost a sound, and the rules that replace them.
 */
@RunWith(RobolectricTestRunner::class)
class DeviceSoundMemoryTest {
    private val fx = RepoFixture()
    private val repo = fx.repository()
    private val jbl = OutputDevice(DeviceKind.BLUETOOTH, "JBL Charge 4")
    private val car = OutputDevice(DeviceKind.BLUETOOTH, "CAR BT")
    private val speaker = OutputDevice(DeviceKind.SPEAKER, "Phone")
    private val curve = listOf(0f, 2f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 1f)

    @After fun tearDown() = fx.close()

    // A: the user's own sound (no profile) is replaced by a bound device's profile and never comes back.
    @Test fun `A unsaved own sound survives a visit to a device with a profile`() = runBlocking {
        val auto = AutoApply(repo)
        auto.onActiveDevice(speaker)
        repo.update { it.copy(loudnessOn = true, loudnessStrength = 0.5f) }
        repo.applySuggestion(jbl.key, "JBL Charge 4", "JBL Charge 4", curve, load = false)
        auto.onActiveDevice(jbl)
        auto.onActiveDevice(speaker)
        assertEquals(true, repo.state.value.loudnessOn)
    }

    // A after a reboot: the BT device is not connected yet, the speaker comes first.
    @Test fun `A2 reboot with BT connecting late keeps the own sound on the speaker`() = runBlocking {
        val auto = AutoApply(repo)
        auto.onActiveDevice(speaker)
        repo.update { it.copy(loudnessOn = true) }
        repo.applySuggestion(car.key, "CAR BT", "CAR BT", curve, load = false)
        repo.flush()
        val after = fx.repository()
        val a2 = AutoApply(after)
        a2.onActiveDevice(speaker)          // boot: speaker first
        a2.onActiveDevice(car)              // car connects
        a2.onActiveDevice(speaker)          // car gone
        assertEquals(true, after.state.value.loudnessOn)
    }

    // B: edits made on a device without a profile are written into another device's profile.
    @Test fun `B edits on an unbound device do not end up in the JBL profile`() = runBlocking {
        val auto = AutoApply(repo)
        val jblId = repo.applySuggestion(jbl.key, "JBL Charge 4", "JBL Charge 4", curve, load = false)
        repo.applySuggestion(car.key, "CAR BT", "CAR BT", curve, load = false)
        auto.onActiveDevice(jbl)
        auto.onActiveDevice(speaker)
        repo.update { it.copy(virtualizerOn = true) }   // tuning the phone speaker
        auto.onActiveDevice(car)
        assertEquals(false, repo.profileForDevice(jbl.key)!!.state.virtualizerOn)
        assertEquals(jblId, repo.profileForDevice(jbl.key)!!.id)
    }

    // C: taking a suggestion switches loudness and bass off.
    @Test fun `C taking a suggestion keeps loudness and bass`() = runBlocking {
        AutoApply(repo).onActiveDevice(speaker)
        repo.update { it.copy(loudnessOn = true, bassOn = true) }
        repo.applySuggestion(speaker.key, "", "Phone speaker", curve, load = true)
        assertEquals(true, repo.state.value.loudnessOn)
        assertEquals(true, repo.state.value.bassOn)
    }

    @Test fun `C2 a suggestion for another device carries the effects too`() = runBlocking {
        AutoApply(repo).onActiveDevice(speaker)
        repo.update { it.copy(loudnessOn = true) }
        repo.applySuggestion(jbl.key, "JBL Charge 4", "JBL Charge 4", curve, load = false)
        val p = repo.profileForDevice(jbl.key)!!.state
        assertEquals(curve, p.gainsDb)
        assertEquals(true, p.loudnessOn)
    }

    @Test fun `a profile bound while the device was away wins over its remembered sound`() = runBlocking {
        val auto = AutoApply(repo)
        auto.onActiveDevice(jbl)
        repo.update { it.copy(loudnessOn = true) }
        auto.onActiveDevice(speaker)
        repo.update { it.withGain(0, -6f) }
        val q = repo.saveAsProfile("Party").getOrThrow()
        repo.bindDevice(jbl.key, q)
        repo.update { it.withGain(0, 0f) }
        assertEquals("Party", auto.onActiveDevice(jbl)!!.name)
        assertEquals(-6f, repo.state.value.gainsDb[0])
    }

    @Test fun `an unchanged profile comes back with what was saved to it in the meantime`() = runBlocking {
        val auto = AutoApply(repo)
        val id = repo.applySuggestion(jbl.key, "JBL Charge 4", "JBL Charge 4", curve, load = false)
        auto.onActiveDevice(jbl)
        auto.onActiveDevice(speaker)
        repo.loadProfile(id)
        repo.update { it.copy(virtualizerOn = true) }
        repo.saveActiveProfile()
        repo.update { it.copy(virtualizerOn = false, bassOn = true) }
        auto.onActiveDevice(jbl)
        assertEquals(true, repo.state.value.virtualizerOn)
        assertEquals(false, repo.state.value.bassOn)
        assertEquals(false, repo.modified.value)
    }

    @Test fun `unsaved edits to a profile come back as unsaved edits`() = runBlocking {
        val auto = AutoApply(repo)
        val id = repo.applySuggestion(jbl.key, "JBL Charge 4", "JBL Charge 4", curve, load = false)
        auto.onActiveDevice(jbl)
        repo.update { it.copy(loudnessOn = true) }
        auto.onActiveDevice(speaker)
        repo.update { it.copy(loudnessOn = false) }
        auto.onActiveDevice(jbl)
        assertEquals(true, repo.state.value.loudnessOn)
        assertEquals(id, repo.activeProfile.value!!.id)
        assertEquals(true, repo.modified.value)
        assertEquals(false, repo.profileForDevice(jbl.key)!!.state.loudnessOn) // nothing written behind the user's back
    }

    @Test fun `a remembered sound whose profile was deleted comes back without it`() = runBlocking {
        val auto = AutoApply(repo)
        val id = repo.applySuggestion(jbl.key, "JBL Charge 4", "JBL Charge 4", curve, load = false)
        auto.onActiveDevice(jbl)
        repo.update { it.copy(loudnessOn = true) }
        auto.onActiveDevice(speaker)
        repo.deleteProfile(id)
        repo.update { it.copy(loudnessOn = false) }
        auto.onActiveDevice(jbl)
        assertEquals(true, repo.state.value.loudnessOn)
        assertEquals(null, repo.activeProfile.value)
    }
}
