package com.example.core.protection

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DomainProfileStoreTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun clear() = context.getSharedPreferences("domain_profiles", Context.MODE_PRIVATE).edit().clear().commit().let { Unit }

    @Test
    fun createsSelectsAndDeletesNamedProfiles() {
        val store = DomainProfileStore(context)
        val profile = store.saveProfile("Work", listOf("Example.com", "reddit.com"))
        store.selectProfile(profile.id)

        assertEquals(setOf("example.com", "reddit.com"), store.activeDomains())
        assertEquals("Work", store.profiles().first { it.id == profile.id }.name)

        store.deleteProfile(profile.id)
        assertEquals(DomainProfileStore.DEFAULT_PROFILE_ID, store.activeProfileId())
    }

    @Test
    fun persistsFocusAutomationPreference() {
        val store = DomainProfileStore(context)
        assertFalse(store.autoActivateDuringFocus())
        store.setAutoActivateDuringFocus(true)
        assertTrue(store.autoActivateDuringFocus())
    }

    @Test fun manualOverrideAndAutomaticProtectionSurviveRecreationWithoutBlockingPausedTimers() {
        val store = DomainProfileStore(context)
        store.setAutoActivateDuringFocus(true)
        assertFalse(store.shouldProtect(false, "focus-1"))
        assertTrue(store.shouldProtect(true, "focus-1"))
        store.setManualProtection(false, "focus-1")
        assertFalse(DomainProfileStore(context).shouldProtect(true, "focus-1"))
        assertTrue(store.shouldProtect(true, "focus-2"))
        store.setManualProtection(true, null)
        assertTrue(store.shouldProtect(false, "break"))
        store.setManualProtection(false, null)
        assertFalse(store.shouldProtect(false, "break"))
    }

    @Test fun temporaryOverrideExpiresAfterRecreationAndInvalidRulesNeverMutateProfiles() {
        var now = 1_000L
        val store = DomainProfileStore(context) { now }
        store.temporarilyUnblock(10_000)
        assertTrue(DomainProfileStore(context) { now }.isTemporarilyUnblocked())
        now = 11_000
        assertFalse(DomainProfileStore(context) { now }.isTemporarilyUnblocked())
        val original = store.activeDomains()
        assertThrows(IllegalArgumentException::class.java) { store.setDomains(listOf("good.com", "bad domain")) }
        assertEquals(original, store.activeDomains())
        assertThrows(IllegalArgumentException::class.java) { store.saveProfile(" ") }
        assertThrows(IllegalArgumentException::class.java) { store.saveProfile("x".repeat(65)) }
        assertThrows(IllegalArgumentException::class.java) { store.selectProfile("missing") }
    }
}
