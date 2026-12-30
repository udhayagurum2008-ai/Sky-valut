package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class B2SigV4SignerTest {

    @Test
    fun `rfc3986Encode preserves unreserved chars and encodes spaces and symbols uppercase`() {
        assertEquals(B2SigV4Signer.sha256Hex(ByteArray(0)), B2SigV4Signer.EMPTY_PAYLOAD_HASH)
        assertEquals("abcXYZ0123-_.~", B2SigV4Signer.rfc3986Encode("abcXYZ0123-_.~"))
        assertEquals("my%20file%2B1%2F2.enc", B2SigV4Signer.rfc3986Encode("my file+1/2.enc"))
    }

    @Test
    fun `buildSignedRequest creates valid AWS4-HMAC-SHA256 headers for OCI R2 and B2`() {
        val creds = listOf(
            CloudAccountConfig(
                provider = CloudProvider.ORACLE_OCI,
                keyId = "oci-ak",
                secretKey = "oci-sk",
                bucketName = "my-oci-bucket",
                endpointUrl = "https://ns1.compat.objectstorage.ap-mumbai-1.oci.customer-oci.com"
            ).toB2Credentials(),
            CloudAccountConfig(
                provider = CloudProvider.CLOUDFLARE_R2,
                keyId = "r2-ak",
                secretKey = "r2-sk",
                bucketName = "my-r2-bucket",
                endpointUrl = "https://acct123.r2.cloudflarestorage.com"
            ).toB2Credentials(),
            CloudAccountConfig(
                provider = CloudProvider.BACKBLAZE_B2,
                keyId = "b2-ak",
                secretKey = "b2-sk",
                bucketName = "my-b2-bucket",
                endpointUrl = "https://s3.us-west-004.backblazeb2.com"
            ).toB2Credentials()
        )
        val expectedRegions = listOf("ap-mumbai-1", "auto", "us-west-004")

        creds.zip(expectedRegions).forEach { (cred, expectedRegion) ->
            assertEquals(expectedRegion, cred.region)
            val req = B2SigV4Signer.buildSignedRequest(
                credentials = cred,
                method = "HEAD",
                objectKey = "vault/v2/abc123.enc"
            )
            val auth = req.header("Authorization").orEmpty()
            assertTrue(auth.startsWith("AWS4-HMAC-SHA256 Credential=${cred.keyId}/"))
            assertTrue(auth.contains("/$expectedRegion/s3/aws4_request"))
            assertTrue(auth.contains("SignedHeaders=host;x-amz-content-sha256;x-amz-date"))
            assertEquals(B2SigV4Signer.EMPTY_PAYLOAD_HASH, req.header("x-amz-content-sha256"))
            assertTrue(req.url.encodedPath.endsWith("/${cred.bucketName}/vault/v2/abc123.enc"))
        }
    }

    @Test
    fun `presignGetUrl clamps expiry safely and includes required SigV4 query parameters`() {
        val cred = B2Credentials(
            keyId = "testKey",
            appKey = "testSecret",
            bucketName = "vault-bucket",
            endpointUrl = "https://acct.r2.cloudflarestorage.com"
        )
        val urlTooShort = B2SigV4Signer.presignGetUrl(cred, "vault/v2/test.enc", expiresSeconds = 5L)
        assertTrue(urlTooShort.contains("X-Amz-Expires=60"))
        assertTrue(urlTooShort.contains("X-Amz-Algorithm=AWS4-HMAC-SHA256"))
        assertTrue(urlTooShort.contains("X-Amz-Signature="))

        val urlTooLong = B2SigV4Signer.presignGetUrl(cred, "vault/v2/test.enc", expiresSeconds = 9_999_999L)
        assertTrue(urlTooLong.contains("X-Amz-Expires=604800"))
    }
}
