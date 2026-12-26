package com.example.procam

/** Deterministic, device-free tests for the callbacks used by CameraSessions. */
fun main() {
    data class Item(val name:String)
    val events=mutableListOf<String>()
    val q=SessionHandoff<Item,Item>(
        { events+="drain "+it.name },{ events+="start "+it.name },{ events+="discard "+it.name })
    val direct=Item("direct")
    val log=Item("KLog")
    val raw=Item("raw")
    val hybrid=Item("hybrid")
    val photo=Item("photo")

    // Active preview -> transient requests -> only the final output should be created.
    q.submit(log,direct)
    q.submit(photo,null)
    q.submit(log,null)
    check(events==listOf("drain direct"))
    q.closed(direct.copy()) // same description, different session identity
    check(events.size==1)
    q.closed(direct)
    q.closed(direct)
    check(events==listOf("drain direct","start KLog"))
    val preview=Item("gpu")
    q.configured(log,preview) { events+="ready" }
    check(!q.busy && events.last()=="ready")

    // RAW not supported -> automatic hybrid preparation after reject.
    q.submit(raw,preview)
    q.closed(preview)
    q.rejected(raw) { q.submit(hybrid,null) }
    check(q.isStarting(hybrid))
    q.configured(hybrid,preview) { events+="recording" }
    check(events.last()=="recording" && !q.busy)

    // Rapid toggles while creating a session. The superseded session must drain.
    q.submit(photo,preview)
    q.closed(preview)
    q.submit(log,null)
    q.configured(photo,direct) { error("stale session accepted") }
    check(q.isClosing(direct) && events.last()=="drain direct")
    q.closed(direct)
    check(q.isStarting(log))
    q.submit(photo,null)
    q.rejected(log) { error("stale failure reported") }
    check(q.isStarting(photo))

    // Activity paused, camera replaced. Delayed callbacks cannot take ownership.
    q.clear()
    q.submit(log,null)
    q.configured(photo,direct) { error("accepted closed device") }
    q.rejected(photo) { error("handled failure twice") }
    check(events.last()=="discard direct" && q.isStarting(log))
    q.configured(log,preview) {}
    q.submit(raw,preview)
    q.clear()
    q.closed(preview)
    check(!q.busy)

    val retry=PreviewRecovery()
    check(retry.failed(true)==PreviewRecovery.Action.REOPEN)
    check(retry.failed(true)==PreviewRecovery.Action.NORMAL_PREVIEW)
    repeat(100) { check(retry.failed(false)==PreviewRecovery.Action.STOP) }
    retry.healthy()
    check(retry.failed(false)==PreviewRecovery.Action.REOPEN)
    check(retry.failed(false)==PreviewRecovery.Action.STOP)
    println("Session handoff, raw rejection, pause, stale callbacks and bounded recovery OK")
}
