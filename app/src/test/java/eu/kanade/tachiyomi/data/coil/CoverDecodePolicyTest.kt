package eu.kanade.tachiyomi.data.coil

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import tachiyomi.core.common.util.system.ImageUtil

@Execution(ExecutionMode.CONCURRENT)
class CoverDecodePolicyTest {

    @Test
    fun `JXL and JP2 never go through the platform decoder`() {
        ImageUtil.ImageType.JXL.let {
            CoverDecodePolicy.platformCanDecode(it, 26) shouldBe false
            CoverDecodePolicy.platformCanDecode(it, 36) shouldBe false
        }
        ImageUtil.ImageType.JP2.let {
            CoverDecodePolicy.platformCanDecode(it, 26) shouldBe false
            CoverDecodePolicy.platformCanDecode(it, 36) shouldBe false
        }
    }

    @Test
    fun `AVIF follows the platform decoder from Android 12`() {
        CoverDecodePolicy.platformCanDecode(ImageUtil.ImageType.AVIF, 30) shouldBe false
        CoverDecodePolicy.platformCanDecode(ImageUtil.ImageType.AVIF, 31) shouldBe true
        CoverDecodePolicy.platformCanDecode(ImageUtil.ImageType.AVIF, 36) shouldBe true
    }

    @Test
    fun `HEIF follows the platform decoder from Android 9`() {
        CoverDecodePolicy.platformCanDecode(ImageUtil.ImageType.HEIF, 27) shouldBe false
        CoverDecodePolicy.platformCanDecode(ImageUtil.ImageType.HEIF, 28) shouldBe true
        CoverDecodePolicy.platformCanDecode(ImageUtil.ImageType.HEIF, 36) shouldBe true
    }

    @Test
    fun `PNG JPEG GIF and WebP stay with the platform decoder`() {
        listOf(
            ImageUtil.ImageType.PNG,
            ImageUtil.ImageType.JPEG,
            ImageUtil.ImageType.GIF,
            ImageUtil.ImageType.WEBP,
        ).forEach { type ->
            CoverDecodePolicy.platformCanDecode(type, 26) shouldBe true
            CoverDecodePolicy.platformCanDecode(type, 36) shouldBe true
        }
    }

    @Test
    fun `an unreadable header still tries the platform decoder`() {
        CoverDecodePolicy.platformCanDecode(null, 26) shouldBe true
        CoverDecodePolicy.platformCanDecode(null, 36) shouldBe true
    }
}
