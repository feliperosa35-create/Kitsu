"""Testa a lógica Kotlin real com saídas simuladas. Requer Python 3, Java e kotlinc."""
from pathlib import Path
import subprocess, tempfile, sys
root = Path(__file__).resolve().parents[2]
src = root / "app/src/main/java/com/example/procam"
enc = (src / "EncoderModule.kt").read_text(encoding="utf8")
rec = (src / "MainRecording.kt").read_text(encoding="utf8")
assert "abortCaptures()" not in rec
assert "Gravação muito curta" not in rec
assert "pendingClipStop" in (src / "CameraSessions.kt").read_text(encoding="utf8")
def block(s,start,end):
    a=s.index(start)
    return s[a:s.index(end,a)]
code = """
import java.nio.ByteBuffer
object MediaCodec {
    const val BUFFER_FLAG_END_OF_STREAM = 4
    class BufferInfo {
        var offset=0; var size=0; var presentationTimeUs=0L; var flags=0
        fun set(o:Int,n:Int,t:Long,f:Int){offset=o;size=n;presentationTimeUs=t;flags=f}
    }
}
object EncoderScanner { const val VP9="vp9" }
typealias MediaFormat = String
class Config(val mime:String,val fps:Int)
class Sink {
    val tracks=mutableListOf<String>()
    val samples=mutableListOf<Triple<Int,Long,Int>>()
    var started=false
    fun addTrack(s:String):Int { check(!started); tracks.add(s); return tracks.lastIndex }
    fun start(){check(!started); started=true}
    fun writeSampleData(track:Int,data:ByteBuffer,info:MediaCodec.BufferInfo){
        check(started && track in tracks.indices && info.size<=data.remaining())
        samples.add(Triple(track,info.presentationTimeUs,info.flags))
    }
}
class Test(val cfg:Config,val realtimeTs:Boolean){
    val result=Sink()
    val muxer:Sink?=result
    val lock=Any()
    fun note(s:String) {}
""" + block(enc,"    private var vTrack", "    @Volatile private var stopping") + block(enc,"    private fun startMuxIfReady","    /** Encerra, finaliza") + """
    fun run(events:String, audio:Boolean):Sink {
        audioOn=audio
        videoFormat="v"
        for((i,c) in events.withIndex()){
            if(c=='a') audioFormat="a"
            val info=MediaCodec.BufferInfo()
            info.set(0,1,100000L+10000L*i,if(i==events.lastIndex) 4 else 0)
            onSample(c=='v',ByteBuffer.wrap(byteArrayOf(1)),info)
        }
        startMuxIfReady(true)
        finishSingleFrame()
        return result
    }
}
class Session {var stopped=0; fun stopRepeating(){stopped++}}
class Ui {var task:Runnable?=null; fun postDelayed(r:Runnable,ms:Long){task=r}}
class MainActivity {
    var recording=true
    var shutterRecording=true
    var session:Session?=Session()
    val ui=Ui()
    var pendingClipStop:Runnable?=null
    var stops=0
    fun stopRecording(){stops++;pendingClipStop=null;recording=false}
}
""" + block(rec,"internal fun MainActivity.requestClipStop()", "// Em alguns aparelhos") + """
fun main(){
    var count=0
    for(mime in listOf("avc","hevc","av1","apv","vp9")) for(rt in listOf(true,false))
    for(fps in listOf(1,18,24,30,60,120)) for(events in listOf("","a","v","vv","av","va","vva","aav","vava","avav")) {
        for(audio in listOf(false,true)){
            if(!audio && 'a' in events)continue
            val sink=Test(Config(mime,fps),rt).run(events,audio)
            val n=events.count{it=='v'}
            check(sink.started==(n>0))
            if(n>0){
                check(sink.tracks.size==if('a' in events) 2 else 1)
                val video=sink.samples.filter{it.first==0}
                check(video.count{it.third==0}==n)
                check(sink.samples.count{it.first==1}==events.count{it=='a'})
                check(video.first().second==if(rt) events.indexOf('v')*10000L else 0L)
                if(n==1 && mime!="vp9"){
                    check(video.last().third==4)
                    check(video.last().second-video.first().second==1000000L/fps)
                } else check(video.size==n)
            }
            count++
        }
    }
    val a=MainActivity()
    a.requestClipStop();a.requestClipStop()
    check(a.session!!.stopped==1 && a.stops==0)
    val old=a.ui.task!!
    a.pendingClipStop!!.run()
    a.recording=true
    a.requestClipStop()
    old.run()
    check(a.stops==1)
    a.ui.task!!.run()
    check(a.stops==2)
    println("OK: $count combinations + double stop, stale callback, timeout")
}
"""
if __name__=="__main__":
    if len(sys.argv)>1:
        Path(sys.argv[1]).write_text(code,encoding="utf8")
    else:
        with tempfile.TemporaryDirectory() as temp:
            path=Path(temp)/"Checks.kt"
            path.write_text(code,encoding="utf8")
            jar=path.with_suffix(".jar")
            subprocess.run(["kotlinc",str(path),"-include-runtime","-d",str(jar)],check=True)
            subprocess.run(["java","-jar",str(jar)],check=True)
