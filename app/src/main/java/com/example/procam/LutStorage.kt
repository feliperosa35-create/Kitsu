package com.example.procam

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputFilter
import android.widget.EditText
import android.widget.Toast
import java.util.concurrent.Executors

internal class LutStorage(private val act:Activity,private val applyPreset:(LutRecipe)->Unit) {
    private val local=act.getSharedPreferences("kitsu_lut_presets",Context.MODE_PRIVATE)
    private val io=Executors.newSingleThreadExecutor()
    private val backup=act.getSharedPreferences("meulut2",Context.MODE_PRIVATE)
    private fun toast(message:String) {
        if(!act.isDestroyed) localizedToast(act,message,Toast.LENGTH_LONG).show()
    }
    fun saveNamed(recipe:LutRecipe) {
        val input=EditText(act).apply {
            displayHint="Nome do preset"
            isSingleLine=true
            filters=arrayOf(InputFilter.LengthFilter(44))
        }
        AlertDialog.Builder(act).setUiTitle("Salvar no Kitsu").setView(input)
            .setUiNegativeButton("Cancelar",null).setUiPositiveButton("Salvar") { _,_->
                val name=input.text.toString().trim()
                fun save() { local.edit().putString(name,recipe.encode()).apply(); toast("Preset salvo · $name") }
                if(name.isEmpty()) toast("Digite um nome para o preset.")
                else if(local.contains(name)) AlertDialog.Builder(act).setUiTitle("Substituir $name?")
                    .setUiNegativeButton("Cancelar",null).setUiPositiveButton("Substituir"){_,_->save()}.show()
                else save()
            }.show()
    }
    fun choose() {
        val names=local.all.keys.sorted().toTypedArray()
        if(names.isEmpty()) { toast("Salve seu primeiro preset para abrir aqui."); return }
        AlertDialog.Builder(act).setUiTitle("Meus presets").setUiItems(names) { _,i->
            val name=names[i]
            AlertDialog.Builder(act).setUiTitle(name).setUiNegativeButton("Cancelar",null)
                .setUiNeutralButton("Excluir") { _,_->
                    AlertDialog.Builder(act).setUiTitle("Excluir $name?")
                        .setUiNegativeButton("Cancelar",null).setUiPositiveButton("Excluir") { _,_->
                            local.edit().remove(name).apply()
                        }.show()
                }.setUiPositiveButton("Aplicar") { _,_->
                    val r=runCatching { LutRecipe.decode(local.getString(name,"")!!) }.getOrNull()
                    if(r==null) toast("Preset inválido.") else applyPreset(r)
                }.show()
        }.show()
    }
    @Suppress("DEPRECATION")
    fun pick(code:Int,recipe:LutRecipe) {
        val read=code==7302
        val intent=Intent(if(read) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type=if(read) "*/*" else "application/octet-stream"
            if(!read) putExtra(Intent.EXTRA_TITLE,if(code==7303) "Kitsu.kitsu" else "Kitsu.cube")
        }
        if(!read) backup.edit().putString("export",recipe.encode()).apply()
        try { act.startActivityForResult(intent,code) }
        catch (_:Exception) { toast("Este aparelho não conseguiu abrir o seletor de arquivos.") }
    }
    fun result(code:Int,uri:Uri?) {
        val frozen=backup.getString("export",null)
        backup.edit().remove("export").apply()
        if(uri==null) return
        io.execute {
            try {
                if(code==7302) {
                    val source=act.contentResolver.openInputStream(uri)!!.use { input ->
                        val data=ByteArray(16385)
                        var n=0
                        while(n<data.size) {
                            val len=input.read(data,n,data.size-n)
                            if(len<=0) break
                            n+=len
                        }
                        require(n<16385)
                        String(data,0,n,Charsets.UTF_8)
                    }
                    val imported=LutRecipe.decode(source)
                    act.runOnUiThread { if(!act.isDestroyed) { applyPreset(imported); toast("Preset aplicado.") } }
                } else {
                    val r=LutRecipe.decode(checkNotNull(frozen))
                    val cube=if(code==7304) LutCompiler().build(r,49) else null
                    act.contentResolver.openOutputStream(uri,"wt")!!.bufferedWriter().use { output ->
                        if(cube!=null) CubeWriter.write(cube,output) else output.write(r.encode())
                    }
                    act.runOnUiThread { toast("Arquivo salvo.") }
                }
            } catch (_:Exception) {
                act.runOnUiThread { toast(if(code==7302) "Escolha um preset .kitsu válido." else "Não foi possível exportar o arquivo.") }
            }
        }
    }
    fun close() { io.shutdown() }
}
