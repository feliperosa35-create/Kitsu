package com.example.procam

import java.io.Writer
import java.util.Locale
import kotlin.math.*

/** Inteiros em décimos da unidade visível. EV usa centésimos. */
internal data class Dial(val key:String, val title:String, val low:Int=-1000, val high:Int=1000,
                         val initial:Int=0, val suffix:String="") {
    val scale get() = if (key=="ev") 100 else 10
    fun number(tick:Int) = String.format(Locale.US, if (scale==100) "%.2f" else "%.1f", tick.toFloat()/scale)
    fun display(tick:Int) = (if (tick>0 && low<0) "+" else "") + number(tick).replace('.',',') + suffix
}

internal object LutTools {
    val tabs = listOf("Luz","Cor","HSL","Seletor","Curvas","Gradação","Detalhes","Efeitos","Análise","Presets")
    val light = listOf(Dial("ev","Exposição",-300,300,0," EV"), Dial("bright","Brilho"),
        Dial("contrast","Contraste"),Dial("pivot","Pivô",100,900,500), Dial("illum","Meios-tons"),
        Dial("highl","Realces"),Dial("shadow","Sombras"),Dial("whites","Brancos"),Dial("blacks","Pretos"))
    val color = listOf(Dial("temp","Temperatura"),Dial("tint","Verde / magenta"),
        Dial("vib","Vibração"),Dial("skin","Proteger pele",0,1000,600),Dial("sat","Saturação"),Dial("hue","Matiz"))
    val hues = intArrayOf(25,60,105,142,195,260,300,345)
    val names = listOf("Vermelho","Laranja","Amarelo","Verde","Ciano","Azul","Roxo","Magenta")
    val swatches = intArrayOf(0xe9554d,0xf39850,0xf2d552,0x61bf70,0x36c8c7,0x478df4,0xa078e6,0xe662ad)
    private fun hsl(prefix:String) = listOf(Dial(prefix+"h","Matiz"),Dial(prefix+"s","Saturação"),Dial(prefix+"l","Luminosidade"))
    val bands = hues.indices.map { hsl("h"+it) + Dial("width"+it,"Alcance",80,900,450,"°") }
    val point = hsl("point") + listOf(Dial("range","Matiz ±",30,1200,230,"°"),
        Dial("chroma","Faixa de cor",10,1000,320),Dial("lightness","Faixa de luz",10,1000,250),
        Dial("feather","Suavidade",0,1000,650))
    val zones = listOf("Sombras","Meios-tons","Realces","Global")
    val wheels = listOf("s","m","h","o").mapIndexed { i,k ->
        listOf(Dial(k+"h","Matiz",0,3599,intArrayOf(2200,600,800,300)[i],"°"),
            Dial(k+"a","Força",0,1000),Dial(k+"y","Luz"),Dial("balance","Equilíbrio"),Dial("blend","Transição",0,1000,500))
    }
    val details = listOf(Dial("sharp","Nitidez",0),Dial("texture","Textura"),Dial("clarity","Claridade"))
    val effects = listOf(Dial("vig","Vinheta",0),Dial("grain","Grão",0),Dial("size","Tamanho",100,2000,1000),
        Dial("glow","Brilho difuso",0),Dial("hal","Halo vermelho",0),Dial("fade","Desbotar",0))
    val spatial = (details+effects.filter { it.key!="fade" }).map { it.key }.toSet()
    val controls = (light+color+bands.flatten()+point+wheels.flatten()+details+effects+
        Dial("picked","Amostra",-1,0xffffff,-1)).associateBy { it.key }
    val curves = listOf("RGB","Luz","Vermelho","Verde","Azul","Matiz × Matiz",
        "Matiz × Sat.","Matiz × Luz","Luz × Sat.")
    fun defaults(index:Int) = if (index<5) listOf(Knot(0,0),Knot(1000,1000)) else listOf(Knot(0,500),Knot(1000,500))
}

internal data class Knot(val x:Int,val y:Int)

internal data class LutRecipe(val values:Map<String,Int> = emptyMap(),
                              val lines:Map<Int,List<Knot>> = emptyMap()) {
    operator fun get(key:String) = values[key] ?: LutTools.controls.getValue(key).initial
    fun unit(key:String) = get(key)*.001f
    fun set(key:String,value:Int): LutRecipe {
        val d=LutTools.controls.getValue(key)
        val v=value.coerceIn(d.low,d.high)
        if (v==get(key)) return this
        return copy(values=if(v==d.initial) values-key else values+(key to v))
    }
    fun points(index:Int) = lines[index] ?: LutTools.defaults(index)
    fun curve(index:Int,points:List<Knot>): LutRecipe {
        require(index in LutTools.curves.indices && points.size in 2..16)
        require(points.first().x==0 && points.last().x==1000 && points.all { it.y in 0..1000 })
        require(points.zipWithNext().all { (a,b) -> b.x-a.x>=12 })
        require(index !in 5..7 || points.first().y==points.last().y)
        return copy(lines=if(points==LutTools.defaults(index)) lines-index else lines+(index to points.toList()))
    }
    fun colorOnly() = copy(values=values.filterKeys { it !in LutTools.spatial })
    fun encode(): String = buildString {
        appendLine("KITSU-LUT 1")
        for ((key,n) in values.toSortedMap()) appendLine("$key=$n")
        for ((index,list) in lines.toSortedMap()) {
            append("curve$index=")
            appendLine(list.joinToString(",") { "${it.x}/${it.y}" })
        }
    }
    companion object {
        fun decode(text:String): LutRecipe {
            require(text.length<=16384)
            val lines=text.trim().lines()
            require(lines.first()=="KITSU-LUT 1")
            var state=LutRecipe()
            val seen=HashSet<String>()
            for (line in lines.drop(1)) {
                val key=line.substringBefore('=')
                val raw=line.substringAfter('=')
                require(seen.add(key))
                if(key.startsWith("curve")) {
                    val i=key.removePrefix("curve").toInt()
                    state=state.curve(i,raw.split(',').map {
                        val pair=it.split('/')
                        require(pair.size==2)
                        Knot(pair[0].toInt(),pair[1].toInt())
                    })
                } else {
                    val d=LutTools.controls.getValue(key)
                    val n=raw.toInt()
                    require(n in d.low..d.high)
                    state=state.set(key,n)
                }
            }
            return state
        }
        fun migrate(legacy:Map<String,*>) : LutRecipe {
            var state=LutRecipe()
            for ((key,value) in legacy) {
                if (key in LutTools.controls && key!="picked" && value is Int) state=state.set(key,value*10)
            }
            return state
        }
    }
}

/** Hermite por trechos com derivadas limitadas para evitar anéis em rampas. */
internal class LutCurve(private val p:List<Knot>) {
    private val slope = FloatArray(p.size-1) { i ->
        (p[i+1].y-p[i].y).toFloat()/(p[i+1].x-p[i].x)
    }
    private val tangent = FloatArray(p.size) { i -> when {
        i==0 -> slope.first()
        i==p.lastIndex -> slope.last()
        slope[i-1]*slope[i]<=0f -> 0f
        else -> 2f*slope[i-1]*slope[i]/(slope[i-1]+slope[i])
    } }
    fun at(x:Float):Float {
        val u=x.coerceIn(0f,1f)*1000f
        var i=0
        while (i<p.lastIndex-1 && u>p[i+1].x) i++
        val w=(p[i+1].x-p[i].x).toFloat()
        val t=(u-p[i].x)/w
        val r=1f-t
        return ((1f+2f*t)*r*r*p[i].y + t*r*r*w*tangent[i] +
            (1f+2f*r)*t*t*p[i+1].y - t*t*r*w*tangent[i+1]).coerceIn(0f,1000f)*.001f
    }
}

internal object CubeWriter {
    fun write(lut:Lut, out:Writer) {
        val n=lut.size
        val v=Array(256) { String.format(Locale.US,"%.7f",it/255.0) }
        if (lut.linear) out.write("# kitsu:space=linear\n")
        out.write("TITLE \"Kitsu Meu LUT\"\nLUT_3D_SIZE $n\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 1 1 1\n")
        for(b in 0 until n) for(g in 0 until n) for(r in 0 until n) {
            val i=((g*n+b)*n+r)*4
            for(k in 0..2) {
                out.write(if (lut.half != null) lut.channel(i+k).toString() else v[lut.rgba[i+k].toInt() and 255])
                out.write(if(k==2) "\n" else " ")
            }
        }
    }
}
