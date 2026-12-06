package io.celox.pegel.device

import io.celox.pegel.data.Profile
import io.celox.pegel.data.SoundRepository

/**
 * Gives every output its own sound. When the active output changes, the sound in use is kept as the
 * old device's own; the new device gets back the sound it last played with, or its bound profile.
 * Only a *change* of device triggers it — the same device reported again must not undo what the
 * user adjusted in the meantime.
 *
 * Nothing is written into a profile here: a sound that comes back with unsaved changes comes back
 * as unsaved changes.
 */
class AutoApply(private val repo: SoundRepository) {

    /** The profile now in use when the device brought a sound with it, or null when nothing changed. */
    suspend fun onActiveDevice(device: OutputDevice?): Profile? {
        device ?: return null
        // Remembered in the repository, not here: this object dies with the service, and a restart
        // on the same output must not reload the profile over what the user changed since.
        val previous = repo.lastDeviceKey
        if (device.key == previous) return null
        previous?.let { repo.rememberSoundFor(it) }
        repo.rememberDevice(device.key)
        repo.seeDevice(device.key, device.name.trim())

        val bound = repo.profileForDevice(device.key)
        val row = repo.deviceRow(device.key)
        // A profile bound to the device since it was last used wins over the sound it left with.
        val boundSinceLeft = bound != null && row?.soundJson != null && row.soundProfileId != bound.id
        if (!boundSinceLeft) {
            repo.restoreSoundFor(device.key)?.let { return it }
            if (row?.soundJson != null) return null // its own sound, without a profile
        }
        bound ?: return null // never used before and nothing bound: keep the sound in use
        repo.loadProfile(bound.id)
        return bound
    }
}
