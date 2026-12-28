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
    @Test fun production100To105OnlyWithSameSigner() {
        val name = "Kitsu.apk"
        val tag = "v1.8.1"
        val stable = UpdatePolicy.Release(tag, false, false, listOf(
            UpdatePolicy.Asset(name, UpdatePolicy.assetUrl(tag,name)!!, 1000, "sha256:$checksum", true)))
        val current = UpdatePolicy.Installed(UpdatePolicy.PRODUCTION, 100, signer)
        val next = UpdatePolicy.Manifest(1, UpdatePolicy.PRODUCTION, 105, "1.8.1", name, checksum, signer)
        assertEquals(105L, UpdatePolicy.evaluate(current, stable, next)?.versionCode)
        assertNull(UpdatePolicy.evaluate(current, stable, next.copy(signer="d".repeat(64))))
        assertNull(UpdatePolicy.evaluate(current.copy(applicationId=UpdatePolicy.PRODUCTION+".recordinglab"), stable, next))
    }
    @Test fun production105To106OnlyWithSameSigner() {
        val name = "Kitsu.apk"
        val tag = "v1.8.2"
        val productionCert = "f1c95bedbea23693ba017247ae43a55a5bb2a96e38a6e9c2446c64d088694c38"
        val stable = UpdatePolicy.Release(tag, false, false, listOf(
            UpdatePolicy.Asset(name, UpdatePolicy.assetUrl(tag,name)!!, 1000, "sha256:$checksum", true)))
        val current = UpdatePolicy.Installed(UpdatePolicy.PRODUCTION, 105, productionCert)
        val next = UpdatePolicy.Manifest(1, UpdatePolicy.PRODUCTION, 106, "1.8.2", name, checksum, productionCert)
        assertEquals(106L, UpdatePolicy.evaluate(current, stable, next)?.versionCode)
        assertNull(UpdatePolicy.evaluate(current, stable, next.copy(signer="d".repeat(64))))
    }
    @Test fun production107To108TemplateRequiresOriginalSigner() {
        val name = "Kitsu.apk"
        val tag = "v1.8.4"
        val productionCert = "f1c95bedbea23693ba017247ae43a55a5bb2a96e38a6e9c2446c64d088694c38"
        val stable = UpdatePolicy.Release(tag, false, false, listOf(
            UpdatePolicy.Asset(name, UpdatePolicy.assetUrl(tag,name)!!, 1000, "sha256:$checksum", true)))
        val current = UpdatePolicy.Installed(UpdatePolicy.PRODUCTION, 107, productionCert)
        val next = UpdatePolicy.Manifest(1, UpdatePolicy.PRODUCTION, 108, "1.8.4", name, checksum, productionCert)
        assertEquals(108L, UpdatePolicy.evaluate(current, stable, next)?.versionCode)
        assertNull(UpdatePolicy.evaluate(current, stable, next.copy(signer="d".repeat(64))))
        assertNull(UpdatePolicy.evaluate(current, stable, next.copy(applicationId=UpdatePolicy.PRODUCTION+".templatefree")))
        assertNull(UpdatePolicy.evaluate(current, stable.copy(prerelease=true), next))
        assertNull(UpdatePolicy.evaluate(current.copy(versionCode=108), stable, next))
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
