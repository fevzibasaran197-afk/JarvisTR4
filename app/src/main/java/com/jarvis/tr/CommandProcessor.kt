package com.jarvis.tr

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import java.util.Locale

object CommandProcessor {

    var onCommandListener: ((command: String, reply: String) -> Unit)? = null
    private val trLocale = Locale("tr", "TR")

    private val appPackages = mapOf(
        "youtube" to "com.google.android.youtube",
        "whatsapp" to "com.whatsapp",
        "chrome" to "com.android.chrome",
        "instagram" to "com.instagram.android",
        "spotify" to "com.spotify.music",
        "tiktok" to "com.zhiliaoapp.musically",
        "haritalar" to "com.google.android.apps.maps",
        "maps" to "com.google.android.apps.maps"
    )

    /**
     * Önce hızlı yerel telefon komutlarını kontrol eder; eşleşmezse Gemini API'ye sorar.
     */
    fun processAsync(context: Context, rawInput: String, onDone: (String) -> Unit) {
        val localReply = processLocal(context, rawInput)
        if (localReply != null) {
            onDone(localReply)
            return
        }

        if (GeminiClient.hasApiKey(context)) {
            val screenInfo = JarvisAccessibilityService.instance?.describeScreen()
            GeminiClient.ask(context, rawInput, screenInfo) { aiReply ->
                notify(rawInput, aiReply)
                onDone(aiReply)
            }
        } else {
            onDone("")
        }
    }

    private fun processLocal(context: Context, rawInput: String): String? {
        val cleaned = rawInput
            .lowercase(trLocale)
            .replace("hey jarvis", "")
            .replace("hey friday", "")
            .replace("jarvis", "")
            .replace("friday", "")
            .replace(Regex("""\s+"""), " ")
            .trim()

        if (cleaned.isEmpty()) {
            return notify(rawInput, "Dinliyorum efendim.")
        }

        val acc = JarvisAccessibilityService.instance

        // Ekranı özetle (Gemini varsa Gemini özetler, yoksa yerel okur)
        if (cleaned.contains("ekranı özetle") || cleaned.contains("ekrani ozetle")) {
            return null // Gemini'ye gönder (ekran bilgisiyle)
        }

        if (cleaned.contains("ekranda ne var") || cleaned.contains("ekranı oku") || cleaned.contains("ekrani oku")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            return notify(rawInput, acc.describeScreen())
        }

        if (cleaned.contains("live kapat") || cleaned.contains("uyku moduna") || cleaned.contains("sessiz ol")) {
            JarvisVoiceService.enterSleepMode()
            return notify(rawInput, "LIVE modu kapatıldı. Hey Jarvis deyince tekrar açılır.")
        }

        if (cleaned == "kapat" || cleaned == "açma kapat" || cleaned == "acma kapat" ||
            cleaned.contains("uygulamayı kapat") || cleaned.contains("uygulamayi kapat")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
            acc.closeCurrentApp()
            return notify(rawInput, "Uygulama kapatılıyor.")
        }

        if ((cleaned.contains("dokun") || cleaned.contains("tıkla") || cleaned.contains("tikla")) &&
            (cleaned.contains("orta") || cleaned.contains("üst") || cleaned.contains("ust") ||
                cleaned.contains("alt") || cleaned.contains("sol") || cleaned.contains("sağ") || cleaned.contains("sag"))) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            val ok = acc.tapByPosition(cleaned)
            return notify(rawInput, if (ok) "Belirtilen konuma dokunuldu." else "Dokunulamadı.")
        }

        if (cleaned == "durdur" || cleaned.contains("videoyu durdur") || cleaned.contains("müziği durdur")) {
            sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PAUSE)
            return notify(rawInput, "Durduruldu.")
        }
        if (cleaned == "oynat" || cleaned == "devam et" || cleaned.contains("videoyu başlat")) {
            sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)
            return notify(rawInput, "Devam ediyor.")
        }
        if (cleaned.contains("sonraki video") || cleaned.contains("sonraki şarkı") || cleaned == "geç") {
            sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            return notify(rawInput, "Sonrakine geçildi.")
        }

        if (cleaned.contains("fener") || cleaned.contains("flaş") || cleaned.contains("flas")) {
            val turnOn = cleaned.contains("aç") || cleaned.contains("ac") || cleaned.contains("yak")
            return notify(rawInput, toggleFlashlight(context, turnOn))
        }

        if (cleaned.contains("sesi aç") || cleaned.contains("sesi ac") || cleaned.contains("ses yükselt")) {
            adjustVolume(context, AudioManager.ADJUST_RAISE)
            return notify(rawInput, "Ses yükseltildi.")
        }
        if (cleaned.contains("sesi kıs") || cleaned.contains("sesi kis") || cleaned.contains("ses azalt")) {
            adjustVolume(context, AudioManager.ADJUST_LOWER)
            return notify(rawInput, "Ses kısıldı.")
        }
        if (cleaned.contains("sessize al") || cleaned.contains("sesi kapat")) {
            adjustVolume(context, AudioManager.ADJUST_MUTE)
            return notify(rawInput, "Telefon sessize alındı.")
        }

        val waResult = handleWhatsAppMessage(context, cleaned, acc)
        if (waResult != null) return notify(rawInput, waResult)

        val smsResult = handleSms(context, cleaned)
        if (smsResult != null) return notify(rawInput, smsResult)

        val callResult = handlePhoneCall(context, cleaned)
        if (callResult != null) return notify(rawInput, callResult)

        val openFirstVideo = Regex("""(ilk\s+video\w*|ilkini|birinci\s+video\w*)\s*(aç|ac|oynat)?""").containsMatchIn(cleaned)

        val isYouTubeSearch = cleaned.contains("youtube") ||
            cleaned.contains("arama yerine") ||
            (cleaned.contains("ara") && openFirstVideo)

        if (isYouTubeSearch && (cleaned.contains("arama") || cleaned.contains("yaz") || cleaned.contains("ara") || openFirstVideo)) {
            val query = extractCleanYouTubeQuery(cleaned)
            if (query.isNotBlank()) {
                if (acc != null) {
                    launchApp(context, "com.google.android.youtube")
                    acc.searchOnYouTube(query, openFirstVideo = openFirstVideo, initialDelayMs = 1800L)
                    val extra = if (openFirstVideo) " ve ilk videoyu açıyorum." else "."
                    return notify(rawInput, "YouTube açılıyor, '$query' aranıyor$extra")
                } else {
                    val intent = Intent(Intent.ACTION_SEARCH).apply {
                        setPackage("com.google.android.youtube")
                        putExtra("query", query)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    return notify(rawInput, "YouTube'da '$query' aranıyor.")
                }
            }
        }

        if (openFirstVideo) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            val ok = acc.clickFirstYouTubeVideo()
            return notify(rawInput, if (ok) "İlk video açılıyor." else "Ekranda video bulunamadı.")
        }

        if (cleaned.contains("chrome") && (cleaned.contains("ara") || cleaned.contains("yaz"))) {
            val query = cleaned
                .replace(Regex("""\b(chrome|chromu|aç|ac|arama yerine|araya|ara|yaz|ve)\b"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (query.isNotBlank()) {
                val url = "https://www.google.com/search?q=" + Uri.encode(query)
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                return notify(rawInput, "Chrome'da '$query' aranıyor.")
            }
        }

        if (cleaned.endsWith("aç") || cleaned.endsWith("ac")) {
            val targetName = cleaned.removeSuffix("aç").removeSuffix("ac").trim()
            if (targetName.contains("ayar")) {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                return notify(rawInput, "Ayarlar açılıyor.")
            }
            if (targetName.contains("kamera")) {
                context.startActivity(Intent("android.media.action.STILL_IMAGE_CAMERA").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                return notify(rawInput, "Kamera açılıyor.")
            }
            val knownPkg = appPackages.entries.firstOrNull { targetName.contains(it.key) }?.value
            if (knownPkg != null && launchApp(context, knownPkg)) {
                return notify(rawInput, "$targetName açılıyor.")
            }
            val dynamicPkg = findInstalledAppByName(context, targetName)
            if (dynamicPkg != null && launchApp(context, dynamicPkg)) {
                return notify(rawInput, "$targetName açılıyor.")
            }
        }

        val typeRegex = Regex("""^(?:ekrana|arama yerine|yazı yerine)?\s*(.+?)\s+yaz$""")
        val typeMatch = typeRegex.find(cleaned)
        if (typeMatch != null) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            val textToType = typeMatch.groupValues[1].trim()
            val ok = acc.typeIntoFocusedOrFirstInput(textToType, submit = false)
            return notify(
                rawInput,
                if (ok) "'$textToType' yazıldı." else "Ekranda yazı yazılacak alan bulunamadı."
            )
        }

        if (cleaned.endsWith("tıkla") || cleaned.endsWith("tikla") || cleaned.endsWith("bas") || cleaned.endsWith("dokun")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            val label = cleaned
                .removeSuffix("tıkla")
                .removeSuffix("tikla")
                .removeSuffix("bas")
                .removeSuffix("dokun")
                .trim()
            if (label.isNotBlank()) {
                val ok = acc.clickByText(label)
                return notify(rawInput, if (ok) "'$label' tıklandı." else "'$label' ekranda bulunamadı.")
            }
        }

        if (cleaned.contains("geri git") || cleaned == "geri") {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            acc.goBack()
            return notify(rawInput, "Geri gidildi.")
        }
        if (cleaned.contains("ana ekran")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            acc.goHome()
            return notify(rawInput, "Ana ekrana dönüldü.")
        }
        if (cleaned.contains("aşağı kaydır") || cleaned.contains("asagi kaydir")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            acc.swipe(down = true)
            return notify(rawInput, "Aşağı kaydırıldı.")
        }
        if (cleaned.contains("yukarı kaydır") || cleaned.contains("yukari kaydir")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            acc.swipe(down = false)
            return notify(rawInput, "Yukarı kaydırıldı.")
        }
        if (cleaned.contains("bildirimler")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            acc.openNotifications()
            return notify(rawInput, "Bildirim paneli açıldı.")
        }
        if (cleaned.contains("son uygulamalar")) {
            if (acc == null) return notify(rawInput, "Erişilebilirlik izni kapalı.")
            acc.openRecents()
            return notify(rawInput, "Son uygulamalar açıldı.")
        }

        // Yerel komut eşleşmedi -> Gemini API'ye düşecek!
        return null
    }

    private fun extractCleanYouTubeQuery(cleaned: String): String {
        var q = cleaned
        q = q.replace(Regex("""\b(ve\s+)?(ilk\s+video\w*|ilkini|birinci\s+video\w*)\s*(aç|ac|oynat|tıkla|tikla)?\b.*"""), "")
        q = q.replace(Regex("""^.*?(?:arama yerine|arama kutusuna|arama çubuğuna|youtubeda|youtube'da)\s*"""), "")
        q = q.replace(Regex("""\b(youtube|youtube'u|aç|ac)\b"""), " ")
        q = q.replace(Regex("""\s+(yaz|ara|arattır|oynat)$"""), "")
        return q.replace(Regex("""\s+"""), " ").trim()
    }

    private fun handleWhatsAppMessage(
        context: Context,
        cleaned: String,
        acc: JarvisAccessibilityService?
    ): String? {
        if (!cleaned.contains("whatsapp") && !cleaned.contains("vatsap") && !cleaned.contains("watsap")) {
            return null
        }
        val rx = Regex("""(?:whatsapp|vatsap|watsap)(?:'tan|tan|ten|dan|den)?\s+(?:mesaj\s+)?(.+?)(?:'ye|'ya|'e|'a|ye|ya)?\s+(.+?)\s*(?:yaz|gönder|gonder|at)$""")
        val m = rx.find(cleaned) ?: return null
        val contactName = m.groupValues[1].trim()
        val messageText = m.groupValues[2].trim()
        if (contactName.isBlank() || messageText.isBlank()) return null

        val number = findContactNumber(context, contactName)
            ?: return "Rehberde '$contactName' bulunamadı."

        val intl = normalizePhoneForWhatsApp(number)
        val url = "https://api.whatsapp.com/send?phone=$intl&text=${Uri.encode(messageText)}"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage("com.whatsapp")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            acc?.scheduleClickWhatsAppSend(delayMs = 2000L)
            "WhatsApp'tan '$contactName' kişisine mesaj gönderiliyor."
        } catch (_: Exception) {
            "WhatsApp açılamadı."
        }
    }

    private fun handleSms(context: Context, cleaned: String): String? {
        if (!cleaned.contains("sms")) return null
        val rx = Regex("""(?:sms\s+)?(.+?)(?:'ye|'ya|'e|'a|ye|ya)?\s+sms(?:le)?\s+(.+?)\s*(?:yaz|gönder|gonder|at)$""")
        val m = rx.find(cleaned) ?: return null
        val contactName = m.groupValues[1].trim()
        val messageText = m.groupValues[2].trim()
        val number = findContactNumber(context, contactName)
            ?: return "Rehberde '$contactName' bulunamadı."
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return "SMS izni verilmemiş."
        }
        return try {
            @Suppress("DEPRECATION")
            SmsManager.getDefault().sendTextMessage(number, null, messageText, null, null)
            "'$contactName' kişisine SMS gönderildi."
        } catch (_: Exception) {
            "SMS gönderilemedi."
        }
    }

    private fun handlePhoneCall(context: Context, cleaned: String): String? {
        if (cleaned.contains("arama yerine") || cleaned.contains("youtube") || cleaned.contains("chrome")) {
            return null
        }
        if (!cleaned.endsWith("ara")) return null
        val target = cleaned
            .removeSuffix("ara")
            .replace(Regex("""('yi|'yı|'yu|'yü|'i|'ı|'u|'ü|yi|yı)$"""), "")
            .trim()
        if (target.isBlank()) return null

        val digitsOnly = target.replace(Regex("""[^0-9+]"""), "")
        val numberToCall = if (digitsOnly.length >= 7) {
            digitsOnly
        } else {
            findContactNumber(context, target) ?: return "Rehberde '$target' bulunamadı."
        }

        val canDirectCall = ContextCompat.checkSelfPermission(
            context, Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        val action = if (canDirectCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
        context.startActivity(Intent(action, Uri.parse("tel:$numberToCall")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        return if (canDirectCall) "'$target' aranıyor." else "'$target' numarası arama ekranına yazıldı."
    }

    private fun sendMediaKey(context: Context, keyCode: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun findContactNumber(context: Context, queryName: String): String? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val normQuery = normalizeTr(queryName)
        var bestNumber: String? = null
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null, null
        )
        cursor?.use { c ->
            val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (c.moveToNext()) {
                val name = c.getString(nameIdx) ?: continue
                val num = c.getString(numIdx) ?: continue
                val normName = normalizeTr(name)
                if (normName == normQuery) return num
                if (bestNumber == null && (normName.contains(normQuery) || normQuery.contains(normName))) {
                    bestNumber = num
                }
            }
        }
        return bestNumber
    }

    private fun normalizePhoneForWhatsApp(raw: String): String {
        var digits = raw.replace(Regex("""[^0-9]"""), "")
        if (digits.startsWith("0") && digits.length == 11) {
            digits = "9$digits"
        } else if (digits.length == 10 && digits.startsWith("5")) {
            digits = "90$digits"
        }
        return digits
    }

    private fun normalizeTr(s: String): String {
        return s.lowercase(trLocale)
            .replace("ı", "i").replace("ğ", "g").replace("ü", "u")
            .replace("ş", "s").replace("ö", "o").replace("ç", "c")
            .trim()
    }

    private fun toggleFlashlight(context: Context, on: Boolean): String {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull() ?: return "Flaş bulunamadı."
            cm.setTorchMode(id, on)
            if (on) "Fener açıldı." else "Fener kapatıldı."
        } catch (_: Exception) {
            "Fener kontrol edilemedi."
        }
    }

    private fun adjustVolume(context: Context, direction: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }

    private fun findInstalledAppByName(context: Context, name: String): String? {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        val apps = pm.queryIntentActivities(intent, 0)
        val normTarget = normalizeTr(name)
        for (info in apps) {
            val label = normalizeTr(info.loadLabel(pm).toString())
            if (label == normTarget || label.contains(normTarget)) {
                return info.activityInfo.packageName
            }
        }
        return null
    }

    private fun launchApp(context: Context, packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return true
    }

    private fun notify(command: String, reply: String): String {
        if (reply.isNotBlank()) {
            onCommandListener?.invoke(command, reply)
        }
        return reply
    }
}
