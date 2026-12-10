package exh.uconfig

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class EHProfileNameTest {

    @Test
    fun `current profile name is Hyoukan`() {
        PROFILE_NAME shouldBe "Hyoukan"
        isHyoukanProfileName(PROFILE_NAME) shouldBe true
    }

    @Test
    fun `legacy Houri profile is removed during reconfiguration`() {
        isHyoukanProfileName("Houri") shouldBe true
    }

    @Test
    fun `unrelated and case-mismatched profiles are left alone`() {
        isHyoukanProfileName("Personal") shouldBe false
        isHyoukanProfileName("hyoukan") shouldBe false
    }
}
