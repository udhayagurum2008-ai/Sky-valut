package com.example.data

import com.example.security.LockoutPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MultiCloudRouterTest {

    @Test
    fun `infers regions accurately for B2 R2 and both OCI endpoint formats`() {
        assertEquals(
            "us-west-004",
            CloudAccountConfig.inferRegionFromHost(CloudProvider.BACKBLAZE_B2, "s3.us-west-004.backblazeb2.com")
        )
        assertEquals(
            "auto",
            CloudAccountConfig.inferRegionFromHost(CloudProvider.CLOUDFLARE_R2, "12345abc.r2.cloudflarestorage.com")
        )
        assertEquals(
            "ap-mumbai-1",
            CloudAccountConfig.inferRegionFromHost(CloudProvider.ORACLE_OCI, "myns.compat.objectstorage.ap-mumbai-1.oraclecloud.com")
        )
        assertEquals(
            "ap-hyderabad-1",
            CloudAccountConfig.inferRegionFromHost(CloudProvider.ORACLE_OCI, "myns.compat.objectstorage.ap-hyderabad-1.oci.customer-oci.com")
        )
    }

    @Test
    fun `rejects plain http S3 endpoint strictly`() {
        val insecure = CloudAccountConfig(
            provider = CloudProvider.BACKBLAZE_B2,
            keyId = "k",
            secretKey = "s",
            bucketName = "my-vault",
            endpointUrl = "http://s3.us-west-004.backblazeb2.com"
        )
        assertNotNull(insecure.validate())
    }

    @Test
    fun `routes uploads to provider with most remaining safe free headroom`() {
        val oracle = CloudAccountConfig(
            provider = CloudProvider.ORACLE_OCI,
            keyId = "ok",
            secretKey = "os",
            bucketName = "oci-vault",
            endpointUrl = "https://ns.compat.objectstorage.ap-mumbai-1.oraclecloud.com"
        )
        val b2 = CloudAccountConfig(
            provider = CloudProvider.BACKBLAZE_B2,
            keyId = "bk",
            secretKey = "bs",
            bucketName = "b2-vault",
            endpointUrl = "https://s3.us-west-004.backblazeb2.com"
        )
        val r2 = CloudAccountConfig(
            provider = CloudProvider.CLOUDFLARE_R2,
            keyId = "rk",
            secretKey = "rs",
            bucketName = "r2-vault",
            endpointUrl = "https://acct.r2.cloudflarestorage.com"
        )
        val pool = mapOf(
            CloudProvider.ORACLE_OCI to oracle,
            CloudProvider.BACKBLAZE_B2 to b2,
            CloudProvider.CLOUDFLARE_R2 to r2
        )

        // Fresh pool picks Oracle (19 GB safe headroom)
        val first = MultiCloudRouter.selectUploadProvider(pool, emptyMap(), 50_000_000L)
        assertEquals(CloudProvider.ORACLE_OCI, first?.provider)

        // Once Oracle hits 18 GB used (1 GB left), routes to B2/R2 (9.5 GB left)
        val second = MultiCloudRouter.selectUploadProvider(
            pool,
            mapOf(CloudProvider.ORACLE_OCI to 18_000_000_000L),
            50_000_000L
        )
        assertEquals(CloudProvider.BACKBLAZE_B2, second?.provider)

        // Once all safe caps are full, returns null (blocks billable overage!)
        val full = MultiCloudRouter.selectUploadProvider(
            pool,
            mapOf(
                CloudProvider.ORACLE_OCI to 19_000_000_000L,
                CloudProvider.BACKBLAZE_B2 to 9_500_000_000L,
                CloudProvider.CLOUDFLARE_R2 to 9_500_000_000L
            ),
            1024L
        )
        assertNull(full)
    }

    @Test
    fun `lockout policy escalates cooldown monotonically`() {
        assertEquals(0L, LockoutPolicy.cooldownDurationMs(4))
        assertEquals(30_000L, LockoutPolicy.cooldownDurationMs(5))
        assertEquals(120_000L, LockoutPolicy.cooldownDurationMs(8))
        assertEquals(300_000L, LockoutPolicy.cooldownDurationMs(12))
        assertEquals(15L, LockoutPolicy.remainingSeconds(25_000L, 10_500L))
        assertEquals(1L, LockoutPolicy.remainingSeconds(10_001L, 10_000L))
        assertEquals(0L, LockoutPolicy.remainingSeconds(9_999L, 10_000L))
        assertEquals(0L, LockoutPolicy.cooldownDurationMs(0))
    }

    @Test
    fun `disabled providers are excluded and exact cap boundary routes safely`() {
        val oracleDisabled = CloudAccountConfig(
            provider = CloudProvider.ORACLE_OCI,
            keyId = "ok",
            secretKey = "os",
            bucketName = "oci-vault",
            endpointUrl = "https://ns.compat.objectstorage.ap-mumbai-1.oraclecloud.com",
            enabled = false
        )
        val r2 = CloudAccountConfig(
            provider = CloudProvider.CLOUDFLARE_R2,
            keyId = "rk",
            secretKey = "rs",
            bucketName = "r2-vault",
            endpointUrl = "https://acct.r2.cloudflarestorage.com",
            safeCapBytes = 1_000L,
            enabled = true
        )
        val pool = mapOf(
            CloudProvider.ORACLE_OCI to oracleDisabled,
            CloudProvider.CLOUDFLARE_R2 to r2
        )
        assertEquals(1_000L, MultiCloudRouter.totalSafePoolBytes(pool))
        assertEquals(CloudProvider.CLOUDFLARE_R2, MultiCloudRouter.selectUploadProvider(pool, mapOf(CloudProvider.CLOUDFLARE_R2 to 500L), 500L)?.provider)
        assertNull(MultiCloudRouter.selectUploadProvider(pool, mapOf(CloudProvider.CLOUDFLARE_R2 to 500L), 501L))
    }
}
