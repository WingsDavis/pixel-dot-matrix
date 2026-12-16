package com.example.core.protection

import android.content.Context
import org.json.JSONObject
import java.util.UUID
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

data class DomainProfile(val id: String, val name: String, val domains: Set<String>)

class DomainProfileStore(context: Context, private val now: () -> Long = System::currentTimeMillis) {
    private val prefs = context.getSharedPreferences("domain_profiles", Context.MODE_PRIVATE)
    val changes = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun profiles(): List<DomainProfile> = readProfiles()
    fun activeProfileId(): String = prefs.getString(KEY_ACTIVE_PROFILE, DEFAULT_PROFILE_ID)
        ?.takeIf { id -> readProfiles().any { it.id == id } } ?: DEFAULT_PROFILE_ID
    fun activeDomains(): Set<String> {
        val id = prefs.getString(KEY_ACTIVE_PROFILE, DEFAULT_PROFILE_ID)
        val profiles = readProfiles()
        return (profiles.firstOrNull { it.id == id } ?: profiles.first { it.id == DEFAULT_PROFILE_ID }).domains
    }

    fun selectProfile(id: String) {
        require(readProfiles().any { it.id == id }) { "Profile no longer exists" }
        commit(prefs.edit().putString(KEY_ACTIVE_PROFILE, id))
    }

    fun saveProfile(name: String, domains: Collection<String> = activeDomains()): DomainProfile {
        val profile = DomainProfile(UUID.randomUUID().toString(), name.trim().also {
            require(it.isNotEmpty() && it.length <= 64 && it.none(Char::isISOControl)) { "Use a profile name of 1-64 characters" }
        }, validate(domains))
        writeProfiles(readProfiles() + profile)
        return profile
    }

    fun deleteProfile(id: String) {
        if (id == DEFAULT_PROFILE_ID) return
        val remaining = readProfiles().filterNot { it.id == id }
        val edit = prefs.edit().putStringSet(KEY_PROFILES, remaining.map(::encode).toSet())
        if (prefs.getString(KEY_ACTIVE_PROFILE, DEFAULT_PROFILE_ID) == id) edit.putString(KEY_ACTIVE_PROFILE, DEFAULT_PROFILE_ID)
        commit(edit)
    }

    fun setDomains(values: Collection<String>) {
        val activeId = activeProfileId()
        val validated = validate(values)
        writeProfiles(readProfiles().map { if (it.id == activeId) it.copy(domains = validated) else it })
    }

    fun addDomain(value: String): Boolean = DomainRules.normalize(value)?.let { setDomains(activeDomains() + it); true } ?: false
    fun removeDomain(value: String) { DomainRules.normalize(value)?.let { setDomains(activeDomains() - it) } }
    fun temporarilyUnblock(durationMs: Long) = commit(prefs.edit().putLong(KEY_UNBLOCK_UNTIL, now() + durationMs.coerceIn(0, 86_400_000)))
    fun unblockUntil(): Long = prefs.getLong(KEY_UNBLOCK_UNTIL, 0L)
    fun isTemporarilyUnblocked(now: Long = this.now()) = now < prefs.getLong(KEY_UNBLOCK_UNTIL, 0L)
    fun autoActivateDuringFocus(): Boolean = prefs.getBoolean(KEY_AUTO_FOCUS, false)
    fun setAutoActivateDuringFocus(enabled: Boolean) = commit(prefs.edit().putBoolean(KEY_AUTO_FOCUS, enabled).remove(KEY_SUPPRESSED_SESSION))
    fun setManualProtection(enabled: Boolean, sessionId: String?) {
        val edit = prefs.edit().putBoolean(KEY_MANUAL_ENABLED, enabled)
        if (!enabled && sessionId != null) edit.putString(KEY_SUPPRESSED_SESSION, sessionId) else edit.remove(KEY_SUPPRESSED_SESSION)
        commit(edit)
    }
    fun shouldProtect(runningFocus: Boolean, sessionId: String): Boolean =
        prefs.getBoolean(KEY_MANUAL_ENABLED, false) || (autoActivateDuringFocus() && runningFocus &&
            prefs.getString(KEY_SUPPRESSED_SESSION, null) != sessionId)
    fun clearAll() {
        // On older Android versions clear() alone does not notify preference observers.
        check(prefs.edit().clear().putBoolean(KEY_AUTO_FOCUS, false).putBoolean(KEY_MANUAL_ENABLED, false).commit()) {
            "Could not delete protection preferences"
        }
    }

    fun restore(profiles: List<DomainProfile>, activeId: String, autoFocus: Boolean) {
        require(profiles.isNotEmpty() && profiles.map { it.id }.distinct().size == profiles.size)
        require(profiles.any { it.id == DEFAULT_PROFILE_ID } && profiles.any { it.id == activeId })
        require(profiles.all { profile -> profile.name.isNotBlank() && profile.domains.all { DomainRules.normalize(it) == it } })
        check(prefs.edit().putStringSet(KEY_PROFILES, profiles.map(::encode).toSet())
            .putString(KEY_ACTIVE_PROFILE, activeId).putBoolean(KEY_AUTO_FOCUS, autoFocus)
            .putLong(KEY_UNBLOCK_UNTIL, 0L).remove(KEY_MANUAL_ENABLED).remove(KEY_SUPPRESSED_SESSION).commit()) { "Could not restore protection preferences" }
    }

    private fun readProfiles(): List<DomainProfile> {
        val stored = prefs.getStringSet(KEY_PROFILES, emptySet()).orEmpty().mapNotNull(::decode)
        return if (stored.isEmpty()) {
            listOf(DomainProfile(DEFAULT_PROFILE_ID, "Default", normalize(prefs.getStringSet("domains", DEFAULT_DOMAINS).orEmpty())))
        } else (stored + if (stored.none { it.id == DEFAULT_PROFILE_ID }) listOf(DomainProfile(DEFAULT_PROFILE_ID, "Default", DEFAULT_DOMAINS)) else emptyList())
            .distinctBy { it.id }.sortedWith(compareBy<DomainProfile> { it.id != DEFAULT_PROFILE_ID }.thenBy { it.name })
    }

    private fun writeProfiles(profiles: List<DomainProfile>) {
        commit(prefs.edit().putStringSet(KEY_PROFILES, profiles.map(::encode).toSet()))
    }

    private fun encode(profile: DomainProfile) = JSONObject().apply {
        put("id", profile.id)
        put("name", profile.name)
        put("domains", profile.domains.joinToString(","))
    }.toString()

    private fun decode(raw: String): DomainProfile? = runCatching {
        val json = JSONObject(raw)
        DomainProfile(json.getString("id"), json.getString("name"), normalize(json.getString("domains").split(',')))
    }.getOrNull()

    private fun normalize(values: Collection<String>) = values.mapNotNull(DomainRules::normalize).toSet()
    private fun validate(values: Collection<String>) = values.map { requireNotNull(DomainRules.normalize(it)) { "Invalid domain: $it" } }.toSet()
    private fun commit(edit: SharedPreferences.Editor) { check(edit.commit()) { "Could not save protection preferences" } }

    companion object {
        const val DEFAULT_PROFILE_ID = "default"
        val DEFAULT_DOMAINS = setOf("facebook.com", "instagram.com", "tiktok.com", "twitter.com", "x.com", "reddit.com", "youtube.com", "news.google.com")
        private const val KEY_PROFILES = "profiles"
        private const val KEY_ACTIVE_PROFILE = "active_profile"
        private const val KEY_UNBLOCK_UNTIL = "unblock_until"
        private const val KEY_AUTO_FOCUS = "auto_focus"
        private const val KEY_MANUAL_ENABLED = "manual_enabled"
        private const val KEY_SUPPRESSED_SESSION = "suppressed_focus_session"
    }
}
