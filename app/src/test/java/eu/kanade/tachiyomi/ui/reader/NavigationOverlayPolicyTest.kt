package eu.kanade.tachiyomi.ui.reader

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

@Execution(ExecutionMode.CONCURRENT)
class NavigationOverlayPolicyTest {

    @Test
    fun `disabled setting keeps overlay hidden after later navigation updates`() {
        navigationOverlayAction(
            isVisible = false,
            firstLaunch = false,
            showOnStart = false,
            navigationEnabled = true,
        ) shouldBe NavigationOverlayAction.NONE
    }

    @Test
    fun `turning setting off hides an already visible overlay`() {
        navigationOverlayAction(
            isVisible = true,
            firstLaunch = false,
            showOnStart = false,
            navigationEnabled = true,
        ) shouldBe NavigationOverlayAction.HIDE
    }

    @Test
    fun `disabled navigation hides an already visible tutorial`() {
        navigationOverlayAction(
            isVisible = true,
            firstLaunch = false,
            showOnStart = true,
            navigationEnabled = false,
        ) shouldBe NavigationOverlayAction.HIDE
    }

    @Test
    fun `enabled setting shows overlay on first launch`() {
        navigationOverlayAction(
            isVisible = false,
            firstLaunch = true,
            showOnStart = true,
            navigationEnabled = true,
        ) shouldBe NavigationOverlayAction.SHOW
    }

    @Test
    fun `disabled setting does not show overlay on first launch`() {
        navigationOverlayAction(
            isVisible = false,
            firstLaunch = true,
            showOnStart = false,
            navigationEnabled = true,
        ) shouldBe NavigationOverlayAction.NONE
    }

    @Test
    fun `visible overlay is left alone while setting remains enabled`() {
        navigationOverlayAction(
            isVisible = true,
            firstLaunch = false,
            showOnStart = true,
            navigationEnabled = true,
        ) shouldBe NavigationOverlayAction.NONE
    }

    @Test
    fun `one-time tutorial force is consumed by its first navigation request`() {
        val request = navigationOverlayRequest(showOnStart = false, force = true)

        request.show shouldBe true
        request.remainingForce shouldBe false
    }

    @Test
    fun `persistent setting does not depend on tutorial force`() {
        val request = navigationOverlayRequest(showOnStart = true, force = false)

        request.show shouldBe true
        request.remainingForce shouldBe false
    }
}
