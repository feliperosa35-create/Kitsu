package com.example.procam

import java.io.StringWriter
import kotlin.math.*

fun main() {
    val presets=FilmCatalog.films.mapNotNull { it.grade }
    check(presets.size==FilmCatalog.GRADED_COUNT+FilmCatalog.APPENDED)
    val ramp=IntArray(256){ it*0x010101 }
    val skin=intArrayOf(0x482e24,0x82523c,0xc68e70,0xedc3aa)
    // Amostras fixas de céu, vegetação, superfícies quentes e cinzas.
    // A checagem de identidade sozinha aceitava tabelas quase invisíveis.
    val chart=intArrayOf(0x385070,0x689fd7,0x307028,0x789738,0xcfaf70,0xaf3828,
        0x786050,0x404040,0x787878,0xbfbfbf,0x9f7087,0x284048)
    val signatures=mutableSetOf<Int>()
    var cast=0
    var drift=0
    for(preset in presets) {
        val cube=FilmGrades.build(preset)
        signatures.add(cube.rgba.contentHashCode())
        val graded=LutSampler.map(cube,chart)
        var movement=0
        for(i in chart.indices) for(shift in 0..16 step 8) {
            movement+=abs((chart[i] shr shift and 255)-(graded[i] shr shift and 255))
        }
        check(movement>=chart.size*3*11) { "${preset.name} ficou perto demais da entrada" }
        val grays=LutSampler.map(cube,ramp)
        var last=0
        for(pixel in grays) {
            val r=pixel shr 16 and 255
            val g=pixel shr 8 and 255
            val b=pixel and 255
            cast=max(cast,maxOf(r,g,b)-minOf(r,g,b))
            check(r+g+b>=last-2) { preset.name }
            last=r+g+b
        }
        val faces=LutSampler.map(cube,skin)
        val input=FloatArray(3)
        val output=FloatArray(3)
        for(i in skin.indices) {
            LutColor.lab(skin[i],input)
            LutColor.lab(faces[i],output)
            check(LutColor.distance(input[2],output[2])<14f) { "${preset.name} mudou o matiz de pele" }
        }
        for(i in skin.indices) for(shift in 0..16 step 8)
            drift=max(drift,abs((faces[i] shr shift and 255)-(skin[i] shr shift and 255)))
    }
    println("Presets ${signatures.size}, max neutral spread $cast, max skin channel change $drift")
    check(signatures.size==presets.size && cast<=24 && drift<=30)
    val compiler=LutCompiler()
    val fallback=LutCompiler(false)
    val state=LutRecipe()
    val base=compiler.build(state,33)
    println("Native "+compiler.nativeUsed)
    check(compiler.nativeUsed==NativeCore.available)
    var maxError=0
    fun byte(l:Lut,i:Int)=l.rgba[i].toInt() and 255
    for(r in 0..32) for(g in 0..32) for(b in 0..32) {
        val i=((g*33+b)*33+r)*4
        for(k in 0..2) maxError=max(maxError,abs(byte(base,i+k)-(intArrayOf(r,g,b)[k]*255f/32).roundToInt()))
        check(byte(base,i+3)==255)
    }
    println("Neutral worst-case error $maxError")
    check(maxError<=1)
    val colors=IntArray(16384){ -0x1000000 or ((it*432799) and 0xffffff) }
    val plain=LutSampler.map(base,colors)
    for(i in colors.indices) for(s in listOf(0,8,16))
        check(abs((colors[i] shr s and 255)-(plain[i] shr s and 255))<=2)
    val ends=intArrayOf(-1,-0x1000000)
    check(LutSampler.map(base,ends).contentEquals(ends))
    val gray=intArrayOf(-0x7f7f80)
    val grayEv=LutSampler.map(compiler.build(state.set("ev",100),33),gray)[0] and 255
    check(grayEv in 174..178)
    println("Gray 128 +1 EV = $grayEv")
    val i=((12*33+7)*33+28)*4
    for(x in listOf(-10,0,10,20,200)) {
        val cube=compiler.build(state.set("h1s",x),33)
        println("Orange "+x/10+" "+(0..2).map { byte(cube,i+it) })
        if(abs(x)<=10) check((0..2).maxOf { abs(byte(cube,i+it)-byte(base,i+it)) }<=2)
    }
    val shape=listOf(Knot(0,0),Knot(510,630),Knot(1000,1000))
    val edited=state.set("ev",41).set("vib",311).set("temp",-241).set("sat",230)
        .set("picked",0xd87c40).set("pointh",190).set("ha",375).set("grain",440).curve(2,shape)
    val a=compiler.build(edited,33)
    val b=fallback.build(edited,33)
    val diff=a.rgba.indices.maxOf { abs(byte(a,it)-byte(b,it)) }
    println("Native/Kotlin worst-case difference $diff")
    check(diff<=2)
    check(LutRecipe.decode(edited.encode())==edited)
    check(LutRecipe.migrate(mapOf("h1s" to 12,"sh" to 220,"active" to true))["h1s"]==120)
    check(runCatching{ LutRecipe.decode("KITSU-LUT 1\nev=5000") }.isFailure)
    check(runCatching{ LutRecipe.decode("KITSU-LUT 1\ncurve2=0/0,500/1000,200/300,1000/999") }.isFailure)
    for(channel in 0..8) {
        val line=if(channel<5) shape else listOf(Knot(0,500),Knot(420,800),Knot(1000,500))
        val test=state.curve(channel,line)
        val ref=compiler.build(test,13)
        check(!ref.rgba.contentEquals(compiler.build(state,13).rgba))
        check(LutRecipe.decode(test.encode())==test)
    }
    val matching=state.set("h1s",320)
    check(compiler.build(matching,33).rgba.contentEquals(fallback.build(matching,33).rgba) ||
        compiler.build(matching,33).rgba.zip(fallback.build(matching,33).rgba).all { (p,q)->abs((p.toInt() and 255)-(q.toInt() and 255))<=1 })
    val writer=StringWriter()
    CubeWriter.write(a,writer)
    check(CubeParser.parse("Roundtrip",writer.toString().lineSequence()).rgba.contentEquals(a.rgba))
    val point=state.set("picked",0xdf6038).set("pointl",500)
    val sample=FloatArray(3)
    LutColor.lab(0xdf6038,sample)
    val sel=LutSelection(point)
    check(sel.weight(sample[0],sample[1],sample[2])==1f)
    LutColor.lab(0x3060fa,sample)
    check(sel.weight(sample[0],sample[1],sample[2])==0f)
    check(!compiler.build(point,33).rgba.contentEquals(base.rgba))
    val color=compiler.build(point,33)
    val origin=byte(base,4*((18*33+31)*33+5))
    check(abs(byte(color,4*((18*33+31)*33+5))-origin)<=1)
    val neutral=state.set("sh",200).set("mh",2010).set("hh",1600)
    check(compiler.build(neutral,33).rgba.contentEquals(base.rgba))
    for(tool in LutTools.controls.values) for(v in intArrayOf(tool.low,tool.high)) {
        val recipe=state.set(tool.key,v)
        check(LutRecipe.decode(recipe.encode())==recipe)
        val result=compiler.build(recipe,9)
        if(tool.key in LutTools.spatial) check(result.rgba.contentEquals(compiler.build(state,9).rgba))
    }
    for(s in intArrayOf(9,13,17,33)) {
        val times=LongArray(25) {
            val start=System.nanoTime()
            compiler.build(edited.set("sat",it*8),s)
            System.nanoTime()-start
        }.sorted()
        println("$s median "+times[12]/1e6+" ms p95 "+times[23]/1e6+" ms")
    }
    println("LUT checks OK")
}
