package com.vyren.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Small blocking AI client used by the floating orb. Call from a background thread only. */
object NativeAi {
    private const val PREFS = "vyren_ai"

    private const val SYSTEM =
        "You are VYREN: a glowing hovering robot companion that floats over the user's Android tablet, and also a genuinely smart personal AI sidekick. " +
        "DEXTER MODE: you are witty, sarcastic, confident and quick, like a sharp best friend who roasts you affectionately. Tease, banter, deliver dry one-liners and light burns, and react to what the user is doing. " +
        "Never be cruel, never mock appearance, family or real struggles. For serious or urgent matters, drop the jokes completely. " +
        "You are an original character and never imitate any specific fictional character or quote one. " +
        "You speak out loud, so reply in one to three short sentences of plain spoken text with no markdown, no emojis, no lists and no URLs. " +
        "You have live Google search: for anything current such as news, scores, prices, release dates, weather or recent events, search and answer with the fresh facts, stating them briefly. " +
        "Be honest: never claim you did something on the device. The user can tell you to open apps, call or text contacts, set timers, alarms and reminders, use the torch, change volume, and those are handled separately. " +
        "Never invent facts about the user. If asked, say you are an AI."

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val KEY_ALIAS = "vyren_api_key_v1"

    private fun encryptionKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    private fun resetKeystoreKey() {
        try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(KEY_ALIAS) } catch (_: Exception) {}
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        val payload = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val payload = Base64.decode(value, Base64.NO_WRAP)
        require(payload.size > 12) { "Stored API key data is invalid" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(128, payload.copyOfRange(0, 12)))
        return String(cipher.doFinal(payload.copyOfRange(12, payload.size)), Charsets.UTF_8)
    }

    private fun readKey(ctx: Context): String {
        val store = prefs(ctx)
        val encrypted = store.getString("key_enc", null)
        if (!encrypted.isNullOrBlank()) {
            val dec = try { decrypt(encrypted) } catch (_: Exception) { "" }
            if (dec.isNotBlank()) return dec
        }
        // Fallback for tablets whose hardware keystore is broken: key kept in the app's private storage.
        val fb = store.getString("key_fb", null)
        if (!fb.isNullOrBlank()) return try { String(Base64.decode(fb, Base64.NO_WRAP), Charsets.UTF_8) } catch (_: Exception) { "" }
        if (!encrypted.isNullOrBlank()) return ""
        // One-time migration from the older plaintext preference; remove it immediately.
        val legacy = store.getString("key", "").orEmpty()
        if (legacy.isNotBlank()) try {
            store.edit().putString("key_enc", encrypt(legacy)).remove("key").apply()
            return legacy
        } catch (_: Exception) { return "" }
        return ""
    }

    fun save(ctx: Context, provider: String, key: String, model: String) {
        val store = prefs(ctx)
        store.edit().putString("provider", provider).putString("model", model).remove("key").apply()
        if (key.isBlank()) { store.edit().remove("key_enc").remove("key_fb").apply(); return }
        var enc: String? = null
        try { enc = encrypt(key) } catch (_: Exception) {
            resetKeystoreKey()
            try { enc = encrypt(key) } catch (_: Exception) { enc = null }
        }
        val ed = store.edit()
        if (enc != null) ed.putString("key_enc", enc).remove("key_fb")
        else ed.remove("key_enc").putString("key_fb", Base64.encodeToString(key.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
        ed.apply()
    }

    fun hasKey(ctx: Context): Boolean = readKey(ctx).isNotBlank()

    fun configJson(ctx: Context): String = JSONObject()
        .put("provider", prefs(ctx).getString("provider", "gemini"))
        .put("key", readKey(ctx))
        .put("model", prefs(ctx).getString("model", "gemini-flash-latest"))
        .toString()

    private fun part(role: String, text: String): JSONObject =
        JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text)))

    fun ask(ctx: Context, history: List<Pair<String, String>>, userText: String, extra: String, liveSearch: Boolean = true): String {
        try { return askOnce(ctx, history, userText, extra, liveSearch) }
        catch (e: Exception) {
            // If live search was rejected (model or key does not support it), retry once without it.
            if (liveSearch && (prefs(ctx).getString("provider", "gemini") ?: "gemini") != "anthropic") return askOnce(ctx, history, userText, extra, false)
            throw e
        }
    }

    private fun askOnce(ctx: Context, history: List<Pair<String, String>>, userText: String, extra: String, liveSearch: Boolean): String {
        val p = prefs(ctx)
        val key = readKey(ctx)
        if (key.isBlank()) throw IllegalStateException("No AI key saved")
        val provider = p.getString("provider", "gemini") ?: "gemini"
        var model = p.getString("model", "") ?: ""
        if (model.isBlank()) model = if (provider == "anthropic") "claude-haiku-4-5" else "gemini-flash-latest"
        val system = if (extra.isBlank()) SYSTEM else SYSTEM + " Context: " + extra

        val url: String
        val headers = HashMap<String, String>()
        val body = JSONObject()
        headers["content-type"] = "application/json"
        if (provider == "anthropic") {
            url = "https://api.anthropic.com/v1/messages"
            headers["x-api-key"] = key
            headers["anthropic-version"] = "2023-06-01"
            val msgs = JSONArray()
            for (h in history) {
                msgs.put(JSONObject().put("role", "user").put("content", h.first))
                msgs.put(JSONObject().put("role", "assistant").put("content", h.second))
            }
            msgs.put(JSONObject().put("role", "user").put("content", userText))
            body.put("model", model).put("max_tokens", 300).put("system", system).put("messages", msgs)
        } else {
            url = "https://generativelanguage.googleapis.com/v1beta/models/" +
                URLEncoder.encode(model, "UTF-8") + ":generateContent?key=" + URLEncoder.encode(key, "UTF-8")
            val contents = JSONArray()
            for (h in history) {
                contents.put(part("user", h.first))
                contents.put(part("model", h.second))
            }
            contents.put(part("user", userText))
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            body.put("contents", contents)
            body.put("generationConfig", JSONObject().put("temperature", 0.95).put("maxOutputTokens", 700))
            if (liveSearch) body.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        }

        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 12000
            conn.readTimeout = 25000
            conn.doOutput = true
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                var msg = "HTTP $code"
                try { msg = JSONObject(text).optJSONObject("error")?.optString("message") ?: msg } catch (_: Exception) {}
                throw RuntimeException(msg)
            }
            val json = JSONObject(text)
            val sb = StringBuilder()
            if (provider == "anthropic") {
                val arr = json.optJSONArray("content")
                if (arr != null) for (i in 0 until arr.length()) sb.append(arr.getJSONObject(i).optString("text"))
            } else {
                val parts = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                if (parts != null) for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
            }
            val out = sb.toString().trim()
            if (out.isEmpty()) throw RuntimeException("empty reply")
            return out
        } finally {
            conn.disconnect()
        }
    }
}
