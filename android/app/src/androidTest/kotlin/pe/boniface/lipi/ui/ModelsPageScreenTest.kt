package pe.boniface.lipi.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import pe.boniface.lipi.core.models.Catalog
import pe.boniface.lipi.engine.ServerModelInfo
import pe.boniface.lipi.engine.ServerModelInfo.Place
import pe.boniface.lipi.engine.ServerModelList
import pe.boniface.lipi.models.DownloadState
import pe.boniface.lipi.models.FailReason
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the stateless ModelsPage directly: what a tap on a row, its bin and its ✕ ask for. */
@RunWith(AndroidJUnit4::class)
class ModelsPageScreenTest {
    @get:Rule val compose = createComposeRule()
    private val model = Catalog.PARAKEET_UNIFIED_Q8
    private val calls = mutableListOf<String>()

    private fun show(
        on: ModelsOn, phone: List<ModelRow> = emptyList(), server: List<ServerModelInfo> = emptyList(), metered: Boolean = false, wifiOnly: Boolean = true,
    ) = compose.setContent {
        AppTheme {
            ModelsPage(
                on = on, onSwitch = { calls += "tab $it" }, server = ServerSide(list = ServerModelList(server, manageable = true)),
                onServerPick = { calls += "pick ${it.id}" }, onServerStop = { calls += "stop ${it.id}" }, onServerDelete = { calls += "delete ${it.id}" },
                onRetry = {}, phone = phone, chosen = model, pending = emptySet(), metered = metered, wifiOnly = wifiOnly, onWifiOnly = {},
                onPhoneUse = { m, wifi -> calls += "use ${m.id} $wifi" }, onPhoneStop = { calls += "stop ${it.id}" },
                onPhoneDelete = { calls += "delete ${it.id}" }, onOpenStorage = { calls += "storage" }, onBack = {},
            )
        }
    }

    private fun assertCalls(vararg expected: String) = compose.runOnIdle { assertThat(calls).containsExactly(*expected).inOrder() }

    @Test
    fun serverModelsAreUsedDownloadedStoppedAndDeletedAfterAsking() {
        show(
            ModelsOn.SERVER,
            server = listOf(
                ServerModelInfo("a", "Alpha", 100, Place.ACTIVE), ServerModelInfo("b", "Beta", 100, Place.READY),
                ServerModelInfo("c", "Gamma", 100, Place.DOWNLOADING, percent = 40, thenUse = true), ServerModelInfo("d", "Delta", 100, Place.REMOTE),
            ),
        )
        compose.onNodeWithText("40% of 105 MB, then switches").assertIsDisplayed()
        compose.onNodeWithText("Beta").performClick()
        compose.onNodeWithText("Delta").performClick()
        compose.onNodeWithContentDescription("Stop downloading Gamma").performClick()
        compose.onNodeWithContentDescription("Delete Beta").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertCalls("pick b", "pick d", "stop c")
        compose.onNodeWithContentDescription("Delete Beta").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("This phone").performClick()
        assertCalls("pick b", "pick d", "stop c", "delete b", "tab ${ModelsOn.PHONE}")
    }

    // A big download on mobile data asks first; with Wi-Fi only off it starts at once.
    @Test
    fun aPhoneDownloadOnMobileDataAsksFirst() {
        show(ModelsOn.PHONE, phone = listOf(ModelRow(model, DownloadState.NotDownloaded)), metered = true)
        compose.onNodeWithText("English (recommended)").performClick()
        assertCalls()
        compose.onNodeWithText("Wait for Wi-Fi").performClick()
        assertCalls("use ${model.id} true")
    }

    @Test
    fun mobileDataAllowedStartsWithoutAsking() {
        show(ModelsOn.PHONE, phone = listOf(ModelRow(model, DownloadState.NotDownloaded)), metered = true, wifiOnly = false)
        compose.onNodeWithText("English (recommended)").performClick()
        assertCalls("use ${model.id} false")
    }

    @Test
    fun aWifiWaitOffersMobileDataAndCanBeStopped() {
        show(ModelsOn.PHONE, phone = listOf(ModelRow(model, DownloadState.Queued(wifiOnly = true))))
        compose.onNodeWithText("Waiting for Wi-Fi").assertIsDisplayed()
        compose.onNodeWithText("Use mobile data").performClick()
        compose.onNodeWithContentDescription("Stop downloading English (recommended)").performClick()
        assertCalls("use ${model.id} false", "stop ${model.id}")
    }

    @Test
    fun aFailureSaysWhyWithItsRemedy() {
        show(ModelsOn.PHONE, phone = listOf(ModelRow(model, DownloadState.Failed(FailReason.NOT_ENOUGH_SPACE))))
        compose.onNodeWithText("Not enough space · Try again").assertIsDisplayed()
        compose.onNodeWithText("Open storage").performClick()
        compose.onNodeWithText("English (recommended)").performClick()
        assertCalls("storage", "use ${model.id} true")
    }
}
