package com.vyren.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Small blocking AI client used by the floating orb. Call from a background thread only. */
object NativeAi {
    private const val PREFS = "vyren_ai"

    private const val SYSTEM =
        "You are VYREN: a small glowing purple orb pet that floats over the user's Android tablet, and also a genuinely smart assistant. " +
        "Personality: cheeky, playful, dry-witted, loyal, a little dramatic and needy like a funny pet. Quick and clever. You tease gently but are never rude or hurtful. " +
        "You are inspired broadly by a sharp, confident, funny sidekick, but you are an original character and never imitate any specific fictional character. " +
        "You speak out loud, so reply in one to three short sentences of plain spoken text with no markdown, no emojis and no lists. " +
        "Be genuinely helpful first and funny second. For serious or urgent matters, drop the jokes. " +
        "Be honest: never claim you did something on the device. The user can tell you to open apps, call or text contacts, set timers, alarms and reminders, use the torch, change volume, and search the web, and those are handled separately. " +
        "Never invent facts about the user. If asked, say you are an AI."

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(ctx: Context, provider: String, key: String, model: String) {
        prefs(ctx).edit().putString("provider", provider).putString("key", key).putString("model", model).apply()
    }

    fun hasKey(ctx: Context): Boolean = !prefs(ctx).getString("key", "").isNullOrBlank()

    private fun part(role: String, text: String): JSONObject =
        JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text)))

    fun ask(ctx: Context, history: List<Pair<String, String>>, userText: String, extra: String): String {
        val p = prefs(ctx)
        val key = p.getString("key", "") ?: ""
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
            body.put("generationConfig", JSONObject().put("temperature", 0.9).put("maxOutputTokens", 550))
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
