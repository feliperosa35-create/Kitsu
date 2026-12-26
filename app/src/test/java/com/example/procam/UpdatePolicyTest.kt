package com.example.procam

import org.junit.Assert.*
import org.junit.Test

class UpdatePolicyTest {
    private val signer="c".repeat(64)
    private val checksum="a".repeat(64)
    private val apkName="kitsu.apk"
    private val tag="v1.8.0-test"
    private val installed=UpdatePolicy.Installed(UpdatePolicy.TEST,8,signer)
    private val apk=UpdatePolicy.Asset(apkName,UpdatePolicy.assetUrl(tag,apkName)!!,1000,"sha256:$checksum",true)
    private val release=UpdatePolicy.Release(tag,false,true,listOf(apk))
    private val m=UpdatePolicy.Manifest(1,UpdatePolicy.TEST,9,"1.8.0",apkName,checksum,signer)
    @Test fun acceptsCompatibleUpdate() {
        assertEquals(9L,UpdatePolicy.evaluate(installed,release,m)?.versionCode)
        assertEquals("${UpdatePolicy.RELEASES}/tag/$tag",UpdatePolicy.evaluate(installed,release,m)?.pageUrl)
    }
    @Test fun rejectsEqualOlderAndInvalidVersions() {
        assertNull(UpdatePolicy.evaluate(installed,release,m.copy(versionCode=8)))
        assertNull(UpdatePolicy.evaluate(installed,release,m.copy(versionCode=7)))
        assertNull(UpdatePolicy.evaluate(installed,release,m.copy(versionCode=Long.MAX_VALUE)))
    }
    @Test fun rejectsOtherChannelsPackagesAndDraft() {
        assertNull(UpdatePolicy.evaluate(installed,release.copy(prerelease=false),m))
        assertNull(UpdatePolicy.evaluate(installed,release.copy(draft=true),m))
        assertNull(UpdatePolicy.evaluate(installed,release,m.copy(applicationId=UpdatePolicy.PRODUCTION)))
        assertNull(UpdatePolicy.evaluate(installed.copy(applicationId="unknown"),release,m))
        val stableTag="v1.8.0"
        val stable=release.copy(tag=stableTag,prerelease=false,assets=listOf(apk.copy(url=UpdatePolicy.assetUrl(stableTag,apkName)!!)))
        assertNotNull(UpdatePolicy.evaluate(installed.copy(applicationId=UpdatePolicy.PRODUCTION),stable,m.copy(applicationId=UpdatePolicy.PRODUCTION)))
    }
    @Test fun rejectsUnexpectedSignerOrChecksum() {
        assertNull(UpdatePolicy.evaluate(installed,release,m.copy(signer="d".repeat(64))))
        assertNull(UpdatePolicy.evaluate(installed,release,m.copy(sha256="b".repeat(64))))
        assertNull(UpdatePolicy.evaluate(installed,release.copy(assets=listOf(apk.copy(digest=null))),m))
    }
    @Test fun verifiesCachedNoticeAndSeparatesOldTestPackage() {
        val page="${UpdatePolicy.RELEASES}/tag/$tag"
        assertNotNull(UpdatePolicy.restore(installed,9,"1.8.0",page,checksum))
        assertNull(UpdatePolicy.restore(installed,8,"1.8.0",page,checksum))
        assertNull(UpdatePolicy.restore(installed,9,"1.8.0","$page/../other",checksum))
        assertNull(UpdatePolicy.restore(installed,9,"1.8.0","https://example.org/",checksum))
        assertNull(UpdatePolicy.evaluate(installed.copy(applicationId=UpdatePolicy.LEGACY_TEST),release,m))
    }
    @Test fun rejectsInvalidAssetOrDestination() {
        assertNull(UpdatePolicy.evaluate(installed,release.copy(assets=listOf(apk.copy(url="https://example.org/kitsu.apk"))),m))
        assertNull(UpdatePolicy.evaluate(installed,release.copy(assets=listOf(apk.copy(uploaded=false))),m))
        assertNull(UpdatePolicy.evaluate(installed,release.copy(assets=listOf(apk,apk)),m))
        assertNull(UpdatePolicy.assetUrl("../wrong",apkName))
    }
}
