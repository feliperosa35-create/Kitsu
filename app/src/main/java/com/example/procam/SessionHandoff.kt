package com.example.procam

/**
 * Single owner (UI thread). Each request is a unique object. Camera callbacks
 * may arrive after a mode change, pause or device replacement.
 */
internal class SessionHandoff<S:Any, R:Any>(
    private val drain:(S)->Unit,
    private val configure:(R)->Unit,
    private val discard:(S)->Unit
) {
    private var closing:S?=null
    private var starting:R?=null
    private var waiting:R?=null
    val busy get()=closing!=null || starting!=null || waiting!=null
    fun isClosing(session:S)=closing===session
    fun isStarting(request:R)=starting===request

    fun submit(request:R, active:S?) {
        waiting=request
        if (active!=null) retire(active)
        else advance()
    }
    private fun retire(session:S) {
        closing=session
        drain(session)
    }
    fun closed(session:S) {
        if (!isClosing(session)) return
        closing=null
        advance()
    }
    private fun advance() {
        if (closing!=null || starting!=null) return
        val request=waiting ?: return
        waiting=null
        starting=request
        configure(request)
    }
    fun configured(request:R, session:S, accept:()->Unit) {
        if (!isStarting(request)) { discard(session); return }
        starting=null
        if (waiting!=null) retire(session) else accept()
    }
    fun rejected(request:R, report:()->Unit) {
        if (!isStarting(request)) return
        starting=null
        if (waiting!=null) advance() else report()
    }
    fun clear() {
        closing=null
        starting=null
        waiting=null
    }
}

/** One device restart with the requested look, then one recovery of the normal preview. */
internal class PreviewRecovery {
    enum class Action { REOPEN, NORMAL_PREVIEW, STOP }
    private var failures=0
    fun failed(logEnabled:Boolean):Action=when (++failures) {
        1 -> Action.REOPEN
        2 -> if (logEnabled) Action.NORMAL_PREVIEW else Action.STOP
        else -> Action.STOP
    }
    fun healthy() { failures=0 }
}
