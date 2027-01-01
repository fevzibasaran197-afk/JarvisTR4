package com.jarvis.tr

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

object GeminiClient {

    private const val PREFS_NAME = "jarvis_prefs"
    private const val KEY_API = "gemini_api_key"
    private const val MODEL_NAME = "gemini-2.5-flash"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun saveApiKey(context: Context, apiKey: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_API, apiKey.trim())
            .apply()
    }

    fun getApiKey(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_API, "") ?: ""
    }

    fun hasApiKey(context: Context): Boolean = getApiKey(context).isNotBlank()

    fun ask(
        context: Context,
        userPrompt: String,
        screenContext: String? = null,
        callback: (String) -> Unit
    ) {
        val apiKey = getApiKey(context)
        if (apiKey.isBlank()) {
            mainHandler.post {
                callback("Bunu yanıtlamak için uygulamaya Gemini API anahtarını ekle.")
            }
            return
        }

        executor.execute {
            val reply = try {
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL_NAME:generateContent?key=$apiKey")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 12_000
                    readTimeout = 20_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }

                val systemPrompt = buildString {
                    append("Sen Jarvis TR adlı Türkçe sesli telefon asistanısın. ")
                    append("Sesli okunacağı için yanıtların kısa, net, doğal ve en fazla 2-3 cümle olsun. ")
                    append("Markdown işaretleri (yıldız, kare vb.) kullanma.")
                    if (!screenContext.isNullOrBlank()) {
                        append("\nKullanıcının şu an telefon ekranında gördüğü bilgiler: ")
                        append(screenContext)
                    }
                }

                val body = JSONObject().apply {
                    put(
                        "system_instruction",
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", systemPrompt))
                        )
                    )
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", userPrompt))
                            )
                        )
                    )
                }

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(body.toString())
                    writer.flush()
                }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val raw = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                conn.disconnect()

                if (code !in 200..299) {
                    "API hatası ($code). Anahtarını kontrol et."
                } else {
                    val json = JSONObject(raw)
                    val text = json
                        .getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getString("text")
                        .trim()
                    if (text.isBlank()) "Yanıt alınamadı." else text
                }
            } catch (e: Exception) {
                "Bağlantı hatası: internetini veya API anahtarını kontrol et."
            }

            mainHandler.post { callback(reply) }
        }
    }
}
