package com.example.procam

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Only explicit fields can pass. Unspecified values stay unknown. */
internal data class KLogTags(val limited:Boolean?,val bt709:Boolean?,val sdr:Boolean?) {
    val mismatch get()=limited==false || bt709==false || sdr==false
    val complete get()=limited==true && bt709==true && sdr==true

    fun describe():String {
        val range=when(limited) { true->"limitada"; false->"completa"; null->"faixa ausente" }
        val standard=when(bt709) { true->"BT.709"; false->"fora de BT.709"; null->"padrão ausente" }
        val transfer=when(sdr) { true->"SDR"; false->"transferência diferente"; null->"transferência ausente" }
        return "$range · $standard · $transfer"
    }
    fun report(container:KLogTags?):String {
        val status=when {
            mismatch || container?.mismatch==true -> "Atenção · marcação divergente"
            container?.complete==true -> "Marcação MP4 compatível"
            complete -> "Trilha compatível · marcação MP4 incompleta"
            else -> "Marcação inconclusiva"
        }
        val box=container?.describe() ?: "sem marcação explícita legível"
        return "$status\nMP4 · $box\nTrilha Android · ${describe()}"
    }
}

/** Read colr in the first AVC/HEVC visual sample entry, skipping media data by box size.
 * Fixed nesting, bounded scans, no allocation proportional to clip duration or declared size.
 */
internal object KLogMp4 {
    private val path=listOf(setOf("moov"),setOf("trak"),setOf("mdia"),setOf("minf"),
        setOf("stbl"),setOf("stsd"),setOf("avc1","avc3","hev1","hvc1"),setOf("colr"))

    fun read(channel:FileChannel):KLogTags? {
        val buf=ByteBuffer.allocate(16)
        var remaining=1024
        fun load(at:Long,n:Int):Boolean {
            buf.clear()
            buf.limit(n)
            while (buf.hasRemaining()) {
                if (channel.read(buf,at+buf.position())<=0) return false
            }
            buf.flip()
            return true
        }
        fun fourCC()=String(ByteArray(4).also { buf.get(it) },Charsets.US_ASCII)
        fun u16()=buf.short.toInt() and 65535
        fun search(start:Long,end:Long,level:Int):KLogTags? {
            var pos=start
            while (end-pos>=8 && --remaining>=0) {
                if (!load(pos,8)) return null
                var size=buf.int.toLong() and 0xffffffffL
                val kind=fourCC()
                var header=8
                if (size==1L) {
                    if (end-pos<16 || !load(pos+8,8)) return null
                    size=buf.long
                    header=16
                } else if (size==0L) size=end-pos
                if (size<header || size>end-pos) return null
                val body=pos+header
                if (kind in path[level]) {
                    if (kind=="colr") {
                        val bytes=minOf(size-header,11L).toInt()
                        if (bytes<10 || !load(body,bytes)) return null
                        val type=fourCC()
                        if (type!="nclx" && type!="nclc") return null
                        val primaries=u16()
                        val transfer=u16()
                        val matrix=u16()
                        val limited=if (type=="nclx" && bytes==11) (buf.get().toInt() and 128)==0 else null
                        val bt=when {
                            primaries !in 1..2 || matrix !in 1..2 -> false
                            primaries==2 || matrix==2 -> null
                            else -> true
                        }
                        val sdr=when (transfer) { 1,6->true; 2->null; else->false }
                        return KLogTags(limited,bt,sdr)
                    }
                    val skip=when(level) { 5->8; 6->78; else->0 }
                    if (size-header>=skip) search(body+skip,pos+size,level+1)?.let { return it }
                }
                pos+=size
            }
            return null
        }
        return search(0,channel.size(),0)
    }
}
