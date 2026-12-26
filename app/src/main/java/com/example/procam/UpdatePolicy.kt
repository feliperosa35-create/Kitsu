package com.example.procam

/** GitHub public release protocol. It deliberately never compares version names lexically. */
internal object UpdatePolicy {
    const val REPOSITORY = "feliperosa35-create/Kitsu"
    const val RELEASES = "https://github.com/$REPOSITORY/releases"
    const val API = "https://api.github.com/repos/$REPOSITORY/releases?per_page=20"
    const val PRODUCTION = "io.github.feliperosa35_create.kitsu"
    const val LEGACY_TEST = "$PRODUCTION.paperlab.filme"
    const val TEST = "$LEGACY_TEST.updater"

    enum class Channel(val applicationId:String, val manifest:String, val prerelease:Boolean) {
        STABLE(PRODUCTION, "kitsu-update-stable.json", false),
        TESTING(TEST, "kitsu-update-test.json", true),
        LEGACY_TESTING(LEGACY_TEST, "kitsu-update-test.json", true)
    }
    fun channel(applicationId:String) = Channel.entries.firstOrNull { it.applicationId == applicationId }
    private val hashPattern = Regex("^[0-9a-f]{64}$")
    private val namePattern = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$")
    data class Installed(val applicationId:String, val versionCode:Long, val signer:String)
    data class Manifest(val schema:Int,val applicationId:String,val versionCode:Long,val versionName:String,
                        val apk:String,val sha256:String,val signer:String)
    data class Asset(val name:String,val url:String,val size:Long,val digest:String?,val uploaded:Boolean)
    data class Release(val tag:String,val draft:Boolean,val prerelease:Boolean,val assets:List<Asset>)
    data class Candidate(val versionCode:Long,val versionName:String,val pageUrl:String,val sha256:String)

    fun assetUrl(tag:String, name:String):String? {
        if (!namePattern.matches(tag) || !namePattern.matches(name)) return null
        return "$RELEASES/download/$tag/$name"
    }
    fun validRelease(release:Release, channel:Channel):Boolean =
        !release.draft && release.prerelease == channel.prerelease && namePattern.matches(release.tag)
    fun asset(release:Release, name:String):Asset? = release.assets.singleOrNull {
        it.name == name && it.uploaded && it.size > 0 && it.url == assetUrl(release.tag,name)
    }
    fun restore(installed:Installed, code:Long, versionName:String, pageUrl:String, sha256:String):Candidate? {
        val prefix="$RELEASES/tag/"
        if (channel(installed.applicationId)==null || code<=installed.versionCode || code>Int.MAX_VALUE ||
            !namePattern.matches(versionName) || !hashPattern.matches(sha256) || !pageUrl.startsWith(prefix) ||
            !namePattern.matches(pageUrl.removePrefix(prefix))) return null
        return Candidate(code,versionName,pageUrl,sha256)
    }
    fun evaluate(installed:Installed, release:Release, m:Manifest):Candidate? {
        val channel = channel(installed.applicationId) ?: return null
        if (!validRelease(release,channel)) return null
        if (m.schema != 1 || m.applicationId != installed.applicationId ||
            m.versionCode <= installed.versionCode || m.versionCode > Int.MAX_VALUE.toLong() ||
            !namePattern.matches(m.versionName) || !m.apk.endsWith(".apk",ignoreCase=true) ||
            !hashPattern.matches(m.sha256) || !hashPattern.matches(installed.signer) ||
            m.signer != installed.signer) return null
        val apk = asset(release,m.apk) ?: return null
        // GitHub's asset digest is independently supplied. Do not offer a release whose
        // declared APK checksum doesn't match the authoritative published asset digest.
        if (apk.digest != "sha256:${m.sha256}") return null
        return restore(installed,m.versionCode,m.versionName,"$RELEASES/tag/${release.tag}",m.sha256)
    }
}
