package com.jarvis.tr

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "JarvisAccessibility"
        var instance: JarvisAccessibilityService? = null
            private set
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "Jarvis v4 Erişilebilirlik Servisi bağlandı.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        Log.w(TAG, "Jarvis Erişilebilirlik Servisi kesildi.")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) instance = null
    }

    fun describeScreen(): String {
        val root = rootInActiveWindow ?: return "Ekran okunamadı."
        val pkg = root.packageName?.toString() ?: ""
        val appLabel = when {
            pkg.contains("youtube") -> "YouTube"
            pkg.contains("whatsapp") -> "WhatsApp"
            pkg.contains("chrome") -> "Chrome"
            pkg.contains("instagram") -> "Instagram"
            pkg.contains("spotify") -> "Spotify"
            pkg.contains("jarvis") -> "Jarvis"
            pkg.contains("launcher") -> "Ana ekran"
            else -> "açık uygulama"
        }

        val items = mutableListOf<String>()
        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null || items.size >= 10) return
            val label = (node.text?.toString() ?: node.contentDescription?.toString() ?: "").trim()
            if (label.length in 2..60 && (node.isClickable || !node.text.isNullOrBlank())) {
                if (items.none { it.equals(label, ignoreCase = true) }) {
                    items.add(label)
                }
            }
            for (i in 0 until node.childCount) {
                collect(node.getChild(i))
            }
        }
        collect(root)

        return if (items.isEmpty()) {
            "Şu an $appLabel açık, okunabilir yazı bulunamadı."
        } else {
            "Şu an $appLabel açık. Ekranda şunları görüyorum: ${items.joinToString(", ")}."
        }
    }

    fun tapByPosition(command: String): Boolean {
        val m = resources.displayMetrics
        val w = m.widthPixels.toFloat()
        val h = m.heightPixels.toFloat()

        val x = when {
            command.contains("sol") -> w * 0.22f
            command.contains("sağ") || command.contains("sag") -> w * 0.78f
            else -> w * 0.50f
        }
        val y = when {
            command.contains("üst") || command.contains("ust") -> h * 0.20f
            command.contains("alt") -> h * 0.82f
            else -> h * 0.50f
        }
        return tap(x, y)
    }

    fun closeCurrentApp(): Boolean {
        val ok = performGlobalAction(GLOBAL_ACTION_RECENTS)
        if (!ok) return goHome()
        handler.postDelayed({
            val m = resources.displayMetrics
            val x = m.widthPixels * 0.5f
            val path = Path().apply {
                moveTo(x, m.heightPixels * 0.55f)
                lineTo(x, m.heightPixels * 0.12f)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 260))
                .build()
            dispatchGesture(gesture, null, null)
            handler.postDelayed({ goHome() }, 400L)
        }, 550L)
        return true
    }

    fun searchOnYouTube(query: String, openFirstVideo: Boolean, initialDelayMs: Long = 1800L) {
        handler.postDelayed({
            val root = rootInActiveWindow ?: return@postDelayed
            val existingInput = findEditableNode(root)
            if (existingInput != null) {
                setTextAndSubmit(existingInput, query, submit = true)
                if (openFirstVideo) {
                    scheduleClickFirstYouTubeVideo(delayMs = 2600L)
                }
                return@postDelayed
            }

            val searchBtn = findNodeByTextOrDesc(root, listOf("ara", "search", "arama"))
            if (searchBtn != null) {
                clickNodeOrParent(searchBtn)
                handler.postDelayed({
                    val newRoot = rootInActiveWindow ?: return@postDelayed
                    val inputNode = findEditableNode(newRoot)
                    if (inputNode != null) {
                        setTextAndSubmit(inputNode, query, submit = true)
                        if (openFirstVideo) {
                            scheduleClickFirstYouTubeVideo(delayMs = 2600L)
                        }
                    }
                }, 900L)
            }
        }, initialDelayMs)
    }

    fun scheduleClickFirstYouTubeVideo(delayMs: Long = 1000L) {
        handler.postDelayed({
            val ok = clickFirstYouTubeVideo()
            if (!ok) {
                handler.postDelayed({ clickFirstYouTubeVideo() }, 1800L)
            }
        }, delayMs)
    }

    fun clickFirstYouTubeVideo(): Boolean {
        val root = rootInActiveWindow ?: return false
        val screenH = resources.displayMetrics.heightPixels
        val candidates = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()

        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val viewId = node.viewIdResourceName?.lowercase() ?: ""
            val desc = node.contentDescription?.toString()?.lowercase() ?: ""

            val looksLikeVideoRow =
                (rect.top > (screenH * 0.14).toInt() &&
                    rect.bottom < (screenH * 0.90).toInt() &&
                    rect.height() > (screenH * 0.10).toInt() &&
                    node.isClickable &&
                    (viewId.contains("video") || viewId.contains("thumbnail") ||
                        desc.contains("dakika") || desc.contains("minute") ||
                        desc.contains("görüntüleme") || desc.contains("view") ||
                        desc.contains("önce") || desc.contains("ago") ||
                        desc.contains("shorts")))

            if (looksLikeVideoRow) {
                candidates.add(rect.top to node)
            }
            for (i in 0 until node.childCount) {
                collect(node.getChild(i))
            }
        }

        collect(root)
        val best = candidates.minByOrNull { it.first }?.second
        if (best != null) {
            return clickNodeOrParent(best)
        }
        return tap(resources.displayMetrics.widthPixels * 0.5f, screenH * 0.30f)
    }

    fun scheduleClickWhatsAppSend(delayMs: Long = 2000L) {
        handler.postDelayed({
            val root = rootInActiveWindow ?: return@postDelayed
            val sendById = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send")
                ?.firstOrNull()
            if (sendById != null) {
                clickNodeOrParent(sendById)
                return@postDelayed
            }
            val sendNode = findNodeByTextOrDesc(root, listOf("gönder", "send"))
            if (sendNode != null) {
                clickNodeOrParent(sendNode)
            }
        }, delayMs)
    }

    fun typeIntoFocusedOrFirstInput(text: String, submit: Boolean = false): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findEditableNode(root) ?: return false
        return setTextAndSubmit(target, text, submit)
    }

    private fun setTextAndSubmit(
        node: AccessibilityNodeInfo,
        text: String,
        submit: Boolean = true
    ): Boolean {
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        val typed = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

        if (submit) {
            handler.postDelayed({
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }
            }, 400L)
        }
        return typed
    }

    fun clickByText(label: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val node = findNodeByTextOrDesc(root, listOf(label.lowercase())) ?: return false
        return clickNodeOrParent(node)
    }

    fun swipe(down: Boolean): Boolean {
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val startY = if (down) metrics.heightPixels * 0.75f else metrics.heightPixels * 0.25f
        val endY = if (down) metrics.heightPixels * 0.25f else metrics.heightPixels * 0.75f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 320))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.isEditable || root.className?.contains("EditText") == true) {
            return root
        }
        for (i in 0 until root.childCount) {
            val found = findEditableNode(root.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun findNodeByTextOrDesc(
        root: AccessibilityNodeInfo?,
        keywords: List<String>
    ): AccessibilityNodeInfo? {
        if (root == null) return null
        val text = root.text?.toString()?.lowercase() ?: ""
        val desc = root.contentDescription?.toString()?.lowercase() ?: ""
        if (keywords.any { kw -> text.contains(kw) || desc.contains(kw) }) {
            return root
        }
        for (i in 0 until root.childCount) {
            val found = findNodeByTextOrDesc(root.getChild(i), keywords)
            if (found != null) return found
        }
        return null
    }
}
