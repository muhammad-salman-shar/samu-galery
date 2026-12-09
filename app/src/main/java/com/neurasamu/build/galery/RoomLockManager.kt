package com.neurasamu.build.galery

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Collections

class RoomLockManager(private val context: Context) {

    companion object {
        private const val PREF_NAME = "samu_room_locks_v1"
        private const val KEY_JSON = "locks_json"
    }

    private data class LockRecord(
        val pinHash: String,
        val question: String,
        val answerHash: String
    )

    private val locks = LinkedHashMap<String, LockRecord>()
    private val sessionUnlocked = Collections.synchronizedSet(HashSet<String>())

    init {
        loadAll()
    }

    fun hasPin(doorId: String): Boolean = synchronized(locks) { locks.containsKey(doorId) }

    fun isLockedNow(doorId: String): Boolean {
        val has = hasPin(doorId)
        return has && !sessionUnlocked.contains(doorId)
    }

    fun isSessionUnlocked(doorId: String): Boolean {
        return hasPin(doorId) && sessionUnlocked.contains(doorId)
    }

    fun setPin(doorId: String, pin: String, recoveryQuestion: String, recoveryAnswer: String): Boolean {
        val cleanPin = pin.trim()
        if (cleanPin.length < 4) return false
        val q = recoveryQuestion.trim().ifEmpty { "What is your favorite word?" }
        val a = recoveryAnswer.trim().lowercase().ifEmpty { "samu" }
        synchronized(locks) {
            locks[doorId] = LockRecord(
                pinHash = sha256(cleanPin),
                question = q,
                answerHash = sha256(a)
            )
            saveAllLocked()
        }
        sessionUnlocked.remove(doorId)
        return true
    }

    fun verifyPin(doorId: String, pin: String): Boolean {
        val rec = synchronized(locks) { locks[doorId] } ?: return true
        return rec.pinHash == sha256(pin.trim())
    }

    fun unlockForSession(doorId: String, pin: String): Boolean {
        if (!verifyPin(doorId, pin)) return false
        sessionUnlocked.add(doorId)
        return true
    }

    fun lockNow(doorId: String) {
        sessionUnlocked.remove(doorId)
    }

    fun removePin(doorId: String, currentPin: String): Boolean {
        if (!verifyPin(doorId, currentPin)) return false
        synchronized(locks) {
            locks.remove(doorId)
            saveAllLocked()
        }
        sessionUnlocked.remove(doorId)
        return true
    }

    fun getRecoveryQuestion(doorId: String): String {
        return synchronized(locks) { locks[doorId]?.question } ?: "What is your favorite word?"
    }

    fun resetPinWithRecovery(doorId: String, answer: String): Boolean {
        val rec = synchronized(locks) { locks[doorId] } ?: return false
        if (rec.answerHash != sha256(answer.trim().lowercase())) return false
        synchronized(locks) {
            locks.remove(doorId)
            saveAllLocked()
        }
        sessionUnlocked.remove(doorId)
        return true
    }

    fun forceRemoveLock(doorId: String) {
        synchronized(locks) {
            locks.remove(doorId)
            saveAllLocked()
        }
        sessionUnlocked.remove(doorId)
    }

    fun getAllLockedDoorIds(): Set<String> {
        val out = HashSet<String>()
        synchronized(locks) {
            for (id in locks.keys) {
                if (!sessionUnlocked.contains(id)) out.add(id)
            }
        }
        return out
    }

    fun getAllPinProtectedDoorIds(): Set<String> = synchronized(locks) { HashSet(locks.keys) }

    private fun sha256(input: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(("samu_salt_$input").toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    private fun loadAll() {
        try {
            val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getString(KEY_JSON, null) ?: return
            val root = JSONObject(raw)
            val keys = root.keys()
            synchronized(locks) {
                locks.clear()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val o = root.optJSONObject(k) ?: continue
                    val ph = o.optString("ph", "")
                    if (ph.isNotEmpty()) {
                        locks[k] = LockRecord(
                            pinHash = ph,
                            question = o.optString("q", "What is your favorite word?"),
                            answerHash = o.optString("ah", sha256("samu"))
                        )
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun saveAllLocked() {
        try {
            val root = JSONObject()
            for ((k, rec) in locks) {
                root.put(
                    k,
                    JSONObject()
                        .put("ph", rec.pinHash)
                        .put("q", rec.question)
                        .put("ah", rec.answerHash)
                )
            }
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_JSON, root.toString())
                .apply()
        } catch (_: Throwable) {
        }
    }
}
