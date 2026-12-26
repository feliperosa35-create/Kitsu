package com.example.procam

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Read-only, unauthenticated HTTPS requests to Kitsu's public GitHub repository. */
internal class GithubUpdateClient {
    private val allowedHosts = setOf("api.github.com","github.com","release-assets.githubusercontent.com","objects.githubusercontent.com")
    fun find(installed:UpdatePolicy.Installed):UpdatePolicy.Candidate? {
        val channel=UpdatePolicy.channel(installed.applicationId) ?: return null
        val releases=JSONArray(get(UpdatePolicy.API,2_000_000))
        var best:UpdatePolicy.Candidate?=null
        var checked=0
        var networkFailure:IOException?=null
        for (i in 0 until releases.length()) {
            val obj=releases.optJSONObject(i) ?: continue
            val array=obj.optJSONArray("assets") ?: continue
            val assets=(0 until array.length()).mapNotNull { j ->
                array.optJSONObject(j)?.let {
                    UpdatePolicy.Asset(it.optString("name"),it.optString("browser_download_url"),
                        it.optLong("size"),it.optString("digest").takeIf { d -> d.isNotBlank() && d!="null" },
                        it.optString("state")=="uploaded")
                }
            }
            val release=UpdatePolicy.Release(obj.optString("tag_name"),obj.optBoolean("draft",true),
                obj.optBoolean("prerelease"),assets)
            if (!UpdatePolicy.validRelease(release,channel)) continue
            val manifest=UpdatePolicy.asset(release,channel.manifest) ?: continue
            if (manifest.size>16_384L) continue
            if (++checked>5) break
            val meta=try {
                val m=JSONObject(get(manifest.url,16_384))
                UpdatePolicy.Manifest(m.optInt("schema"),m.optString("applicationId"),m.optLong("versionCode",-1),
                    m.optString("versionName"),m.optString("apk"),m.optString("sha256"),m.optString("signerSha256"))
            } catch (error:IOException) {
                networkFailure=error
                continue
            } catch (_:org.json.JSONException) { continue }
            val candidate=UpdatePolicy.evaluate(installed,release,meta) ?: continue
            if (candidate.versionCode > (best?.versionCode ?: installed.versionCode)) best=candidate
        }
        if(best==null && networkFailure!=null) throw networkFailure
        return best
    }

    private fun get(address:String, maxBytes:Int):String {
        var current=URL(address)
        repeat(4) {
            if (Thread.currentThread().isInterrupted) throw IOException("Interrupted")
            if(current.protocol!="https" || current.host !in allowedHosts || current.userInfo!=null ||
                (current.port!=-1 && current.port!=443)) throw IOException("Unexpected destination")
            val conn=current.openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects=false
                conn.connectTimeout=5000
                conn.readTimeout=5000
                conn.setRequestProperty("User-Agent","Kitsu-Update/1")
                conn.setRequestProperty("Accept",if(current.host=="api.github.com") "application/vnd.github+json" else "application/octet-stream")
                when (val code=conn.responseCode) {
                    301,302,303,307,308 -> {
                        val location=conn.getHeaderField("Location") ?: throw IOException("Missing redirect")
                        current=URL(current,location)
                    }
                    200 -> {
                        if(conn.contentLengthLong>maxBytes) throw IOException("Response too large")
                        return conn.inputStream.use { input ->
                            val out=ByteArrayOutputStream()
                            val buf=ByteArray(4096)
                            while (true) {
                                if (Thread.currentThread().isInterrupted) throw IOException("Interrupted")
                                val n=input.read(buf)
                                if(n<0) break
                                if(out.size()+n>maxBytes) throw IOException("Response too large")
                                out.write(buf,0,n)
                            }
                            out.toByteArray().toString(Charsets.UTF_8)
                        }
                    }
                    else -> throw IOException("GitHub HTTP $code")
                }
            } finally { conn.disconnect() }
        }
        throw IOException("Too many redirects")
    }
}
