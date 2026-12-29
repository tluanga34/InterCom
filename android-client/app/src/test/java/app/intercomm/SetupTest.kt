package app.intercomm

import android.Manifest
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetwork

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
class SetupTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val team = Team("1", "Riverside Stage", "", "K7M2-QX4D")

    /** Saves pictures to compare with the design, in build/screens. */
    private fun picture(name: String, statusBar: Int = 32, screen: @Composable () -> Unit) {
        compose.setContent {
            Box(Modifier.fillMaxSize().background(Ink.Background).padding(top = statusBar.dp)) { screen() }
        }
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun team(state: SetupState) = @Composable { TeamScreen(state, {}, {}, {}, {}, {}, {}) }

    @Test fun name() = picture("1") { NameScreen(SetupState(), {}, {}) }
    @Test fun join() = picture("2", screen = team(SetupState()))
    @Test fun scan() = picture("2a", 0) { Box(Modifier.background(Ink.Control)) { ScanOverlay {} } }
    @Test fun noServer() = picture("2b", screen = team(SetupState(serverMissing = true)))
    @Test fun wrongToken() =
        picture("2c", screen = team(SetupState(token = "K7M2-QX4E", tokenError = "No team has that token")))
    @Test fun createTeam() = picture("3") { CreateTeamScreen(SetupState(), {}, {}, {}) }
    @Test fun invite() = picture("4") { InviteScreen(team, "192.168.0.181:8080") {} }

    private val crew = listOf("Asha", "Dina", "Jo", "Lena", "Mika", "Ravi", "Sam", "Theo").map {
        Member(it, it, if (it == "Lena") Status.Away else if (it == "Dina") Status.Off else Status.On)
    }

    private fun home(shift: ShiftState, mic: Boolean = false) =
        @Composable { HomeScreen("Riverside Stage", "Sam", shift, mic, {}, {}, {}) }

    @Test fun home() = picture("5d", screen = home(ShiftState(true, true, crew = crew)))
    @Test fun outOfRange() = picture("5c", screen = home(ShiftState(true, outOfRange = true, crew = crew)))
    @Test fun alone() = picture("5e", screen = home(ShiftState(true, true, crew = crew.filter { it.name == "Sam" })))
    @Test fun noMicrophone() = picture("5f", screen = home(ShiftState(live = true, crew = crew), mic = true))

    @Test fun `goes on shift by default, but not after switching off`() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        var shown by mutableStateOf(true)
        compose.setContent { if (shown) Home(team, "Sam", {}, {}) }
        compose.waitForIdle()
        assertEquals(ShiftService::class.java.name, shadowOf(app).nextStartedService?.component?.className)

        ShiftService.end(app)
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        assertNull(shadowOf(app).nextStartedService)

        compose.onNode(isToggleable()).performClick()
        compose.waitForIdle()
        assertEquals(ShiftService::class.java.name, shadowOf(app).nextStartedService?.component?.className)
        assertTrue(Settings(app).wantsShift)
    }

    @Test fun `searches the crew`() {
        compose.setContent { home(ShiftState(true, true, crew = crew))() }
        val search = compose.onNodeWithContentDescription("Search crew and groups")
        search.performTextInput("mi")
        compose.onNodeWithText("Mika").assertExists()
        compose.onNodeWithText("Asha").assertDoesNotExist()
        search.performTextInput("x")
        compose.onNodeWithText("No crew or groups match \"mix\"").assertExists()
    }

    /** Needs a running backend: set INTERCOMM_TEST_SERVER to its address. */
    @Test fun `goes on and off shift on a real server`() {
        val server = System.getenv("INTERCOMM_TEST_SERVER")
        assumeTrue(server != null)
        val (sam, asha) = runBlocking { Backend.signUp(server!!, "Sam") to Backend.signUp(server, "Asha") }
        val team = runBlocking {
            Backend.createTeam(server!!, sam, "Shift", "").also { Backend.joinTeam(server, asha, it.token) }
        }
        val app = RuntimeEnvironment.getApplication()
        Settings(app).apply { this.server = server!!; this.team = team; login = sam; name = "Sam" }
        fun ashaSees() = runBlocking { Backend.crew(server!!, asha) }.first { it.name == "Sam" }.status

        val service = Robolectric.buildService(ShiftService::class.java).create().startCommand(0, 1)
        val callbacks = shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks.toList()
        callbacks.forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
        until("live") { ShiftService.state.value.live }
        assertEquals(listOf(Status.Off, Status.On), ShiftService.state.value.crew.map { it.status })
        assertEquals(Status.On, ashaSees())

        callbacks.forEach { it.onLost(ShadowNetwork.newInstance(1)) }
        until("out of range") { ShiftService.state.value.outOfRange }
        until("server sees it") { ashaSees() == Status.Away }
        callbacks.forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
        until("back") { ShiftService.state.value.live && ashaSees() == Status.On }

        service.destroy()
        until("off shift") { ashaSees() == Status.Off }
        assertEquals(false, ShiftService.state.value.on)
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            Thread.sleep(20)
        }
    }

    /** Needs a running backend: set INTERCOMM_TEST_SERVER to its address. */
    @Test fun `creates and joins teams on a real server`() {
        val server = System.getenv("INTERCOMM_TEST_SERVER")
        assumeTrue(server != null)
        val app = RuntimeEnvironment.getApplication()
        val settings = Settings(app).apply { this.server = server!! }

        val sam = phone()
        sam.proceed()
        assertEquals("Enter your name", sam.state.value.nameError)
        sam.setName(" Sam ")
        sam.proceed()
        sam.settle()
        assertEquals(false, sam.state.value.serverMissing)
        sam.setTeamName("Riverside Stage")
        sam.createTeam()
        sam.settle()
        assertEquals(Screen.Invite, sam.state.value.screen)
        val created = settings.team!!
        val samId = settings.login!!.id

        // The same app data, cleared, stands in for a second phone.
        settings.team = null
        settings.login = null
        val asha = phone()
        asha.setName("Asha")
        asha.proceed()
        asha.settle()
        asha.setToken("AAAA-AAAA")
        asha.join()
        asha.settle()
        assertEquals("No team has that token", asha.state.value.tokenError)
        asha.openCamera(true)
        asha.scanned(JoinCode(server!!, created.token))
        asha.settle()
        assertEquals(Screen.Home, asha.state.value.screen)
        assertEquals(created, settings.team)
        assertNotEquals(samId, settings.login!!.id)

        // A server that lost its data: the phone signs up again by itself.
        settings.team = null
        settings.login = Login("00000000-0000-0000-0000-000000000000", "gone", "Asha")
        val again = phone()
        again.setToken(created.token)
        again.join()
        again.settle()
        assertEquals(Screen.Home, again.state.value.screen)

        settings.team = null
        val lost = phone()
        lost.proceed()
        lost.settle()
        lost.setAddress("127.0.0.1:9")
        lost.tryAgain()
        lost.settle()
        assertEquals("No InterComm server at that address", lost.state.value.addressError)
    }

    private fun phone(): SetupModel {
        val app = RuntimeEnvironment.getApplication()
        val manager = shadowOf(app.getSystemService(ConnectivityManager::class.java))
        val model = SetupModel(app)
        model.onVisible()
        manager.networkCallbacks.forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
        return model
    }

    private fun SetupModel.settle() {
        val end = System.currentTimeMillis() + 10_000
        do {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        } while (state.value.busy && System.currentTimeMillis() < end)
        assertEquals("still busy", false, state.value.busy)
    }
}
