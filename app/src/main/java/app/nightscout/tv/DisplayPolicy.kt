package app.nightscout.tv

internal object DisplayPolicy {
    fun needsPolling(previewVisible: Boolean, windowOpen: Boolean) = previewVisible || windowOpen

    fun isStale(timestamp: Long?, now: Long, limitIndex: Int): Boolean {
        if (timestamp == null) return false
        val minutes = listOf(10, 15, 20, 30, 45)[limitIndex.coerceIn(0, 4)]
        return now - timestamp > minutes * 60_000L
    }

    fun showAge(overlay: Boolean, stale: Boolean, enabled: Boolean) = !overlay || stale || enabled
}
