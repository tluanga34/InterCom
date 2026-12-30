package app.intercomm

import android.Manifest
import android.app.NotificationManager
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.os.Looper
import org.robolectric.shadows.ShadowNetworkCapabilities
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import android.os.PowerManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import android.provider.Settings as AndroidSettings
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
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
    @Test fun invite() = picture("4") { InviteScreen(team, "192.168.0.181:8080", {}) {} }

    private val crew = listOf("Asha", "Dina", "Jo", "Lena", "Mika", "Ravi", "Sam", "Theo").map {
        Member(it, it, if (it == "Lena") Status.Away else if (it == "Dina") Status.Off else Status.On)
    }

    private val latest = listOf(
        Message("s", 9, "group:s", "Asha", "Mic 4 is crackling, can you check it?", 0),
        Message("l", 8, "group:l", "Ravi", "Dimmer 3 is\nback on", 0),
        Message("t", 7, "group:t", "Sam", "Set change in five", 0),
        Message("a", 6, "crew:Asha", "Asha", "Can you cover the desk for ten minutes?", 0),
        Message("d", 5, "crew:Dina", "Sam", "Doors open at six", 0),
        Message("j", 4, "crew:Jo", "Jo", "Can someone bring gaffer tape to the front of house desk?", 0),
        Message("n", 3, "crew:Lena", "Lena", "Back in ten minutes", 0),
        Message("m", 2, "crew:Mika", "Sam", "Thanks!", 0),
        Message("r", 1, "crew:Ravi", "Ravi", "Generator is refuelled", 0),
    ).associateBy { it.chat }

    private fun home(shift: ShiftState, mic: Boolean = false, unread: Map<String, Int> = mapOf("crew:Asha" to 1, "crew:Jo" to 1)) =
        @Composable { HomeScreen("Riverside Stage", "Sam", shift, unread, latest, mic, {}, {}, {}, {}, emptyList(), {}) }

    @Test fun home() = picture("5d", screen = home(ShiftState(true, true, crew = crew)))
    @Test fun outOfRange() = picture("5c", screen = home(ShiftState(true, outOfRange = true, crew = crew)))
    @Test fun alone() = picture("5e", screen = home(ShiftState(true, true, crew = crew.filter { it.name == "Sam" })))
    @Test fun noMicrophone() = picture("5f", screen = home(ShiftState(live = true, crew = crew), mic = true))

    private val groups = listOf(
        Group("s", "Sound", 0, "Sam", listOf("Sam", "Asha", "Ravi")), Group("l", "Lights", 1, "Jo", listOf("Jo", "Sam")),
        Group("t", "Stage", 2, "Sam", listOf("Sam", "Mika", "Theo")),
    )
    private val busyShift = ShiftState(true, true, crew = crew, groups = groups)
    private val talk = listOf(
        Message("1", 1, "group:s", "Asha", "Mic 4 is crackling, can you check it?", 0),
        Message("2", 2, "group:s", "Sam", "On my way.", 60_000),
        Message("3", 3, "group:s", "Ravi", "Spare cable is in the blue case.", 180_000),
        Message("4", null, "group:s", "Sam", "Swapped it. Sounds clean now.", 240_000),
    )

    private val seenByOne = Marks(reads = mapOf("group:s" to mapOf("Asha" to 2L)))
    private val medical = Alert("m", "Asha", "Medical at Gate 2", 0, mapOf("Ravi" to Alert.ON_IT))
    private val mine = medical.copy(sender = "Sam", replies = medical.replies + mapOf("Asha" to Alert.SEEN, "Jo" to Alert.SEEN))
    @Test fun alertGoingOn() = picture("5l", screen = home(called.copy(alerts = listOf(medical))))
    @Test fun newAlert() = picture("13") { NewAlertScreen(false, null, {}, "Medical at Gate 2") {} }
    @Test fun alertReceived() = picture("13b", 0) { Box(Modifier.background(Ink.Red).padding(top = 32.dp)) { AlertScreen(medical, "Sam", crew, {}, {}) } }
    @Test fun alertStatus() = picture("13c") { AlertStatusScreen(mine, "Sam", crew, true, true, {}, {}, {}) }
    @Test fun talking() = picture(
        "8d",
        screen = callOf(
            groups[0], Call("group:s", now - 260_000, "Asha", listOf("Asha", "Ravi", "Sam")),
            inCall.copy(micOn = true, holding = true, me = Person("Sam", "Sam", true, true), others = inCall.others.map { it.copy(micOn = false) }),
        ),
    )
    private fun test(call: TestCall?) = @Composable { TestCallScreen(call, 100_000, true, {}, {}, {}) }
    @Test fun testCall() = picture("12b", screen = test(null))
    @Test fun testRinging() = picture("12c") { TestRingingScreen {} }
    @Test fun testWorks() = picture("12d", screen = test(TestCall("t", 0, 1, locked = true, worked = true)))
    @Test fun testFailed() = picture("12e", screen = test(TestCall("t", 0)))
    @Test fun testWaiting() = picture("12f", screen = test(TestCall("t", 100_000)))

    @Test fun `sends an alert once there is something to say`() {
        var sent = ""
        compose.setContent { NewAlertScreen(false, null, {}) { sent = it } }
        compose.onNodeWithText("Send alert").performClick()
        assertEquals("", sent)
        compose.onNodeWithText("Security").performClick()
        compose.onNodeWithContentDescription("What's happening, and where?").performTextInput("the bar ")
        compose.onNodeWithText("Send alert").performClick()
        assertEquals(setOf("Security", "at", "the", "bar"), sent.split(" ").toSet())
    }

    @Test fun `one tap sends a quick reply, which hides while typing`() {
        val sent = mutableListOf<String>()
        compose.setContent { PrivateChatScreen(crew[0], "Sam", busyShift, talk, {}, { sent += it }, {}) }
        compose.onNodeWithText("Need help").performClick()
        assertEquals(listOf("Need help"), sent)
        compose.onNodeWithContentDescription("Message Asha").performTextInput("a")
        compose.onNodeWithText("Need help").assertDoesNotExist()
    }

    @Test fun `talks only while the button is held`() {
        val heard = mutableListOf<Boolean>()
        compose.setContent { Column { HoldToTalkButton(inCall, Ink.Red) { heard += it } } }
        compose.onNodeWithText("Hold to talk").performTouchInput { down(center) }
        assertEquals(listOf(true), heard)
        compose.onNodeWithText("Hold to talk").performTouchInput { up() }
        assertEquals(listOf(true, false), heard)
    }

    @Test fun unread() = picture("5g", screen = home(busyShift, unread = mapOf("group:l" to 3, "crew:Asha" to 1, "crew:Jo" to 1)))
    @Test fun group() = picture("6") {
        GroupChatScreen(groups[0], "Sam", busyShift.copy(live = false, marks = seenByOne), talk, false, null, {}, {}, {}, {}, {}, {}, {})
    }

    private val now = SystemClock.elapsedRealtime()
    private val called = busyShift.copy(calls = listOf(Call("group:s", now - 260_000, "Asha", listOf("Asha", "Ravi"))))
    private val inCall = CallState(
        "group:s", inCall = true, connected = true, joinedAt = now - 252_000, speakerOn = true, me = Person("Sam", "Sam", false, false),
        others = listOf(Person("Asha", "Asha", true, true), Person("Ravi", "Ravi", false, false)),
    )

    @Test fun callOnHome() = picture("5", screen = home(called))
    @Test fun callAlert() = picture("5b") {
        Box {
            home(called)()
            CallAlert(groups[0], "Asha", {}, {})
        }
    }
    @Test fun homeDuringCall() = picture("5h") {
        Column {
            InCallBar("Sound call", groups[0].accent, inCall, {}, {})
            home(called.copy(calls = listOf(called.calls[0].copy(people = listOf("Asha", "Sam")))))()
        }
    }
    @Test fun groupCalled() = picture("6c") {
        GroupChatScreen(groups[0], "Sam", called, talk, false, null, {}, {}, {}, {}, {}, {}, {})
    }
    private fun callOf(group: Group, call: Call, state: CallState) = @Composable {
        GroupCallScreen(group, "Sam", busyShift.copy(calls = listOf(call)), state, {}, {}, {}, {}, {})
    }
    @Test fun callRinging() = picture(
        "8",
        screen = callOf(
            groups[0], Call("group:s", now - 8_000, "Sam", listOf("Sam"), mapOf("Asha" to "ringing", "Ravi" to "ringing")),
            inCall.copy(joinedAt = now - 8_000, others = emptyList()),
        ),
    )
    @Test fun call() = picture(
        "8b", screen = callOf(groups[0], Call("group:s", now - 260_000, "Asha", listOf("Asha", "Ravi", "Sam")), inCall),
    )
    @Test fun callStatuses() = picture(
        "8c",
        screen = callOf(
            groups[2].copy(members = crew.map { it.id }),
            Call(
                "group:t", now - 21_000, "Asha", listOf("Asha", "Sam", "Theo"),
                mapOf("Jo" to "ringing", "Mika" to "declined", "Ravi" to "busy"),
            ),
            inCall.copy(
                chat = "group:t", joinedAt = now - 21_000,
                others = listOf(Person("Asha", "Asha", true, true), Person("Theo", "Theo", false, false)),
            ),
        ),
    )

    @Test fun `names people in a call`() {
        assertEquals("Asha", namesOf(listOf("Asha"), crew))
        assertEquals("Asha and Ravi", namesOf(listOf("Asha", "Ravi"), crew))
        assertEquals("Asha, Ravi and 2 more", namesOf(listOf("Asha", "Ravi", "Jo", "gone"), crew))
        assertEquals("1:02:05", clock(3725))
    }
    @Test fun private() = picture("6b") { PrivateChatScreen(
        crew[0], "Sam", busyShift.copy(marks = Marks(reads = mapOf("crew:Asha" to mapOf("Asha" to 2L)))), talk.map { it.copy(chat = "crew:Asha") },
        {}, {}, {},
    ) }
    @Test fun incoming() = picture("9") { IncomingScreen("Asha", "Sound group", null, {}, {}) }
    @Test fun incomingGroup() = picture("9c") { IncomingGroupScreen(groups[0], called) {} }
    @Test fun privateCall() = picture("10") {
        PrivateCallScreen(
            "Asha", inCall.copy(chat = "crew:Asha", joinedAt = now - 86_000, speakerOn = false, micOn = true, others = inCall.others.take(1)),
            {}, {}, {}, {}, {},
        )
    }
    @Test fun calling() = picture("10b") {
        PrivateCallScreen("Asha", CallState("crew:Asha", inCall = true, ringing = true, micOn = true), {}, {}, {}, {}, {})
    }
    @Test fun members() = picture("6d") { 
        MembersScreen(
            "Sound", crew.filter { it.id in groups[0].members }.sortedByDescending { it.id == "Sam" }, "Sam", true, false, null, {},
            "Add crew", {}, { "group owner".takeIf { _ -> it == "Sam" } }, { "Remove".takeIf { _ -> it != "Sam" } }, {},
        )
    }
    @Test fun addCrew() = picture("6e") {
        AddCrewScreen(groups[0], crew.filter { it.id !in groups[0].members }, false, null, {}, {})
    }
    @Test fun editGroup() = picture("6f") { EditGroupScreen(groups[0], false, null, {}, {}, {}) }
    @Test fun leaveGroup() = picture("6g") {
        ConfirmSheet("Leave Sound?", "You won't get its messages or calls. Someone in the group can add you back.", "Leave group", false, null, {}, {})
    }
    @Test fun newGroup() = picture("7") { NewGroupScreen(crew.filter { it.id != "Sam" }, false, null, {}, { _, _ -> }) }

    private val owned = Team("1", "Riverside Stage", "Main stage crew, Saturday and Sunday", "K7M2-QX4E", "Sam", listOf("Asha"))

    @Test fun teamMembers() = picture("11") {
        TeamMembersScreen(owned, "Sam", busyShift, false, null, {}, {}, { _, _, _ -> }, {}, {})
    }
    @Test fun editTeam() = picture("11c") { EditTeamScreen(owned, false, null, {}, { _, _ -> }, {}, {}) }
    @Test fun leaveTeam() = picture("11e") {
        home(called)()
        LeaveTeamSheet(owned, "Sam", 8, true, false, null, {}, {})
    }
    @Test fun leaveTeamOutOfRange() = picture("11i") {
        home(ShiftState(true, outOfRange = true, crew = crew))()
        LeaveTeamSheet(owned, "Sam", 8, false, false, null, {}, {})
    }
    @Test fun getApp() = picture("4b") { GetAppScreen("192.168.0.10:8080") {} }
    @Test fun updateReady() = picture("5j") {
        HomeScreen("Riverside Stage", "Sam", called, mapOf("crew:Asha" to 1, "crew:Jo" to 1), latest, false, {}, {}, {}, {}, emptyList(), {}) {
            HomePanel("Update ready", "Version 0.8.0. Restarts the app", "Update") {}
        }
    }
    @Test fun setUpPhone() = picture("5k") {
        HomeScreen("Riverside Stage", "Sam", called, mapOf("crew:Asha" to 1, "crew:Jo" to 1), latest, false, {}, {}, {}, {}, emptyList(), {}) {
            HomePanel("Set up this phone", "So calls reach you when it's locked", "Set up") {}
        }
    }
    @Config(qualifiers = "w390dp-h1044dp-xhdpi")
    @Test fun phoneSetup() = picture("12") {
        PhoneSetupScreen(
            listOf(
                SetupCheck("Connect to Wi-Fi", true, "Connected", "Not connected", "Connect") {},
                SetupCheck("Turn off mobile data", true, "Off", "Still on", "Turn off") {},
                SetupCheck("Microphone", true) {}, SetupCheck("Notifications", true) {},
                SetupCheck("Run in the background", false) {}, SetupCheck("Calls over the lock screen", true) {},
            ),
            Brand.of("vivo"), {}, {}, {},
        )
    }

    private fun firstSetup(ready: Boolean) = @Composable {
        val checks = listOf(
            SetupCheck("Connect to Wi-Fi", ready, "Connected", "Not connected", "Connect") {},
            SetupCheck("Turn off mobile data", false, "Off", "Still on", "Turn off", optional = true) {},
            SetupCheck("Microphone", ready) {}, SetupCheck("Notifications", ready) {},
            SetupCheck("Run in the background", false, optional = true) {},
            SetupCheck("Calls over the lock screen", false, optional = true) {},
        )
        PhoneSetupScreen(checks, Brand.of("vivo"), {}, {}, {}, first = true)
    }
    @Config(qualifiers = "w390dp-h966dp-xhdpi")
    @Test fun firstSetup() = picture("0", screen = firstSetup(false))
    @Config(qualifiers = "w390dp-h966dp-xhdpi")
    @Test fun firstSetupDone() = picture("0b", screen = firstSetup(true))

    @Test fun `a new phone needs Wi-Fi, microphone and notifications before going on`() {
        val app = RuntimeEnvironment.getApplication()
        val wifi = app.getSystemService(ConnectivityManager::class.java)
        val sim = shadowOf(app.getSystemService(TelephonyManager::class.java))
        sim.setSimState(TelephonyManager.SIM_STATE_READY)
        sim.setDataEnabled(true)
        fun wifi(on: Boolean) = wifi.allNetworks.forEach {
            val able = ShadowNetworkCapabilities.newInstance()
            if (on) shadowOf(able).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            shadowOf(wifi).setNetworkCapabilities(it, able)
        }
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
        val setup = SetupModel(app).also(phones::add)
        assertEquals(Screen.Phone, setup.state.value.screen)
        compose.setContent {
            val state by setup.state.collectAsState()
            SetupScreens(state, setup)
        }
        compose.onNodeWithText("Skip for now").assertDoesNotExist()
        fun check(ready: Boolean, wifiOn: Boolean, microphone: Boolean, notify: Boolean) {
            wifi(wifiOn)
            if (microphone) shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
            else shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
            notifications.setNotificationsEnabled(notify)
            compose.mainClock.advanceTimeBy(2_000)
            compose.onNodeWithText("Continue").performScrollTo().run { if (ready) assertIsEnabled() else assertIsNotEnabled() }
        }
        check(false, wifiOn = false, microphone = true, notify = true)
        check(false, wifiOn = true, microphone = false, notify = true)
        check(false, wifiOn = true, microphone = true, notify = false)
        check(true, wifiOn = true, microphone = true, notify = true)
        compose.onNodeWithText("Continue").performClick()
        compose.onNodeWithText("Proceed").assertExists()
        assertTrue("Turn off mobile data" in phoneSetupLeft(app))
        assertEquals("done before", Screen.Name, SetupModel(app).also(phones::add).state.value.screen)
        Settings(app).team = team
        Settings(app).phoneSetupDone = false
        assertEquals("already in a team", Screen.Home, SetupModel(app).also(phones::add).state.value.screen)
    }

    @Test fun `the reminder stays until everything optional is done`() {
        val app = RuntimeEnvironment.getApplication()
        val sim = shadowOf(app.getSystemService(TelephonyManager::class.java))
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        Settings(app).phoneSetupDone = true
        sim.setSimState(TelephonyManager.SIM_STATE_READY)
        sim.setDataEnabled(false)
        power.setIgnoringBatteryOptimizations(app.packageName, false)
        val lock = "Calls over the lock screen" // Robolectric can't allow this one.
        assertEquals(listOf("Run in the background", lock), phoneSetupLeft(app))
        power.setIgnoringBatteryOptimizations(app.packageName, true)
        assertEquals(listOf(lock), phoneSetupLeft(app))
        sim.setDataEnabled(true)
        assertEquals(listOf("Turn off mobile data", lock), phoneSetupLeft(app))
    }

    @Test fun `phone setup shows what this phone allows`() {
        compose.setContent { PhoneSetup({}) {} }
        compose.onNodeWithContentDescription("Allow Microphone").assertExists()
        val app = RuntimeEnvironment.getApplication()
        val sim = shadowOf(app.getSystemService(TelephonyManager::class.java))
        sim.setSimState(TelephonyManager.SIM_STATE_READY)
        sim.setDataEnabled(true)
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithContentDescription("Turn off mobile data").performClick()
        assertEquals(AndroidSettings.ACTION_NETWORK_OPERATOR_SETTINGS, shadowOf(app).nextStartedActivity.action)
        sim.setSimState(TelephonyManager.SIM_STATE_ABSENT)
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithContentDescription("Turn off mobile data").assertDoesNotExist()
        compose.onNodeWithText("Done").performScrollTo().performClick()
        assertTrue(Settings(RuntimeEnvironment.getApplication()).phoneSetupDone)
        assertEquals(Brand.Oppo, Brand.of("OnePlus"))
        assertEquals(Brand.Other, Brand.of("Google"))
    }

    /** A stand-in server, as the real one has no app newer than this one. */
    @Test fun `downloads an update, and refuses one cut short`() {
        val apk = ByteArray(700_000) { it.toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var offered = BuildConfig.VERSION_CODE
        var served = apk
        server.createContext("/") { exchange ->
            val body = if (exchange.requestURI.path == "/intercomm.apk") served
            else """{"release":{"code":$offered,"name":"9.9","size":${apk.size}}}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val address = "127.0.0.1:${server.address.port}"
        val app = RuntimeEnvironment.getApplication()
        runBlocking { Updates.check(address) }
        assertNull("not newer", Updates.state.value.release)
        offered++
        runBlocking { Updates.check(address) }
        assertEquals("9.9", Updates.state.value.release?.name)

        served = apk.copyOf(1000)
        Updates.install(app, address)
        until("cut short") { Updates.state.value.error != null }
        assertNull(shadowOf(app).nextStartedActivity)
        served = apk
        Updates.install(app, address)
        until("downloaded") { Updates.state.value.progress == null }
        // Opening the installer is checked on a phone: FileProvider can't handle Windows paths.
        assertTrue(File(app.cacheDir, "update/intercomm-$offered.apk").readBytes().contentEquals(apk))
        server.stop(0)
        offered = 0
    }

    @Test fun noLongerIn() = picture(
        "2d", screen = team(SetupState(tokenError = "You're no longer in Riverside Stage. Ask for its token to join again.")),
    )

    @Test fun `co-owners remove ordinary members, after a question`() {
        var me by mutableStateOf("Dina")
        val removed = mutableListOf<String>()
        compose.setContent { TeamMembersScreen(owned, me, busyShift, false, null, {}, {}, { _, _, _ -> }, removed::add, {}) }
        compose.onNodeWithContentDescription("Remove Jo").assertDoesNotExist()
        me = "Asha"
        compose.onNodeWithContentDescription("Remove Sam").assertDoesNotExist()
        compose.onNodeWithContentDescription("Manage Jo").assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove Jo").performClick()
        assertEquals(emptyList<String>(), removed)
        compose.onNodeWithText("Remove Jo?").assertExists()
        compose.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
            File("build/screens/11b.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        compose.onAllNodesWithText("Remove").onLast().performClick()
        assertEquals(listOf("Jo"), removed)
    }

    @Test fun `the owner chooses co-owners and hands over the team`() {
        var team by mutableStateOf(owned)
        val asked = mutableListOf<String>()
        fun save(name: String) = compose.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
            File("build/screens/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        compose.setContent {
            TeamMembersScreen(team, "Sam", busyShift, false, null, {}, {}, { id, role, then ->
                asked += "$id $role"
                if (role == "owner") team = team.copy(owner = id, coOwners = listOf("Asha", "Sam"))
                then()
            }, { asked += "$it removed" }, {})
        }
        compose.onNodeWithContentDescription("Manage Jo").performClick()
        save("11g")
        compose.onNodeWithText("Make co-owner").performClick()
        compose.onNodeWithText("Make co-owner").assertDoesNotExist()
        compose.onNodeWithContentDescription("Manage Asha").performClick()
        compose.onNodeWithText("Make ordinary member").performClick()
        compose.onNodeWithContentDescription("Manage Jo").performClick()
        compose.onNodeWithText("Make owner").performClick()
        save("11h")
        assertEquals(listOf("Jo co-owner", "Asha member"), asked)
        compose.onNodeWithText("Make owner").performClick()
        assertEquals("Jo owner", asked.last())
        compose.onNodeWithContentDescription("Manage Jo").assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove Dina").assertExists()
        assertEquals(team, Team.parse(team.toJson()))
    }

    @Test fun `only the owner can delete the team`() {
        var delete by mutableStateOf<(() -> Unit)?>(null)
        compose.setContent { EditTeamScreen(owned, false, null, {}, { _, _ -> }, {}, delete) }
        compose.onNodeWithText("New team token").assertExists()
        compose.onNodeWithText("Delete team").assertDoesNotExist()
        delete = {}
        compose.onNodeWithText("Delete team").assertExists()
    }

    /** Needs a running backend: set INTERCOMM_TEST_SERVER to its address. */
    @Test fun `is removed from a team, joins again and leaves, on a real server`() {
        val server = System.getenv("INTERCOMM_TEST_SERVER")
        assumeTrue(server != null)
        val app = RuntimeEnvironment.getApplication()
        val (sam, asha) = runBlocking { Backend.signUp(server!!, "Sam") to Backend.signUp(server, "Asha") }
        val old = runBlocking {
            Backend.createTeam(server!!, sam, "Stage", "").let { Backend.joinTeam(server, asha, it.token) }
        }
        val settings = Settings(app).apply { this.server = server!!; team = old; login = asha; name = "Asha" }
        fun shift() = Robolectric.buildService(ShiftService::class.java).create().startCommand(0, 1).also {
            shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks.toList()
                .forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
            until("live") { ShiftService.state.value.live && ShiftService.state.value.on }
        }
        val service = shift()
        val setup = phone()
        runBlocking { Backend.editTeam(server!!, sam, "River", "New") }
        until("renamed") { setup.state.value.team?.name == "River" }
        assertEquals("River", settings.team?.name)

        runBlocking { Backend.removeFromTeam(server!!, sam, asha.id) }
        until("removed") { setup.state.value.screen == Screen.Team && !setup.state.value.busy }
        assertEquals("You're no longer in River. Ask for its token to join again.", setup.state.value.tokenError)
        assertNull(settings.team)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()

        setup.setToken(old.token)
        setup.join()
        setup.settle()
        assertEquals("No team has that token", setup.state.value.tokenError)
        val token = runBlocking { Backend.team(server!!, sam) }.team.token
        setup.setToken(token)
        setup.join()
        setup.settle()
        assertEquals(Screen.Home, setup.state.value.screen)
        assertEquals(token, settings.team?.token)

        val again = shift()
        TeamModel(app).leaveTeam()
        until("left") { setup.state.value.screen == Screen.Team && !setup.state.value.busy }
        assertNull("no warning after choosing to leave", setup.state.value.tokenError)
        assertEquals(1, runBlocking { Backend.team(server!!, sam) }.crew.size)
        again.destroy()
    }

    /** Needs a running backend: set INTERCOMM_TEST_SERVER to its address. */
    @Test fun `leaves while the server is out of reach, and tells it later`() {
        val server = System.getenv("INTERCOMM_TEST_SERVER")
        assumeTrue(server != null)
        val app = RuntimeEnvironment.getApplication()
        val (sam, asha) = runBlocking { Backend.signUp(server!!, "Sam") to Backend.signUp(server, "Asha") }
        val team = runBlocking {
            Backend.createTeam(server!!, sam, "Away", "").also { Backend.joinTeam(server, asha, it.token) }
        }
        fun crew() = runBlocking { Backend.team(server!!, asha) }.crew.map { it.id }
        val settings = Settings(app).apply { this.server = "127.0.0.1:1"; this.team = team; login = sam; name = "Sam" }
        val setup = phone(wifi = false)
        val model = TeamModel(app)
        model.leaveTeam()
        until("request over") { !model.state.value.busy }
        assertNull(model.state.value.error)
        until("left") { setup.state.value.screen == Screen.Team && !setup.state.value.busy }
        assertNull("no warning after choosing to leave", setup.state.value.tokenError)
        assertNull(settings.team)
        assertNull("the next team gets a new login", settings.login)
        runBlocking { tellAboutLeaving(settings) }
        assertEquals("still to be told", sam.id, settings.leaving.single().login.id)
        assertEquals(setOf(sam.id, asha.id), crew().toSet())

        settings.server = server!! // Back, at another address.
        setup.setToken(team.token)
        setup.join()
        until("joined again") { setup.state.value.screen == Screen.Home && !setup.state.value.busy }
        assertEquals(emptyList<Leave>(), settings.leaving)
        assertNotEquals(sam.id, settings.login!!.id)
        assertEquals("not in the team twice", setOf(asha.id, settings.login!!.id), crew().toSet())
        assertEquals("ownership was passed on", asha.id, runBlocking { Backend.team(server, asha) }.team.owner)
    }

    @Test fun `only the owner can edit a group or remove people`() {
        var me by mutableStateOf("Asha")
        compose.setContent {
            GroupChatScreen(groups[0], me, busyShift, talk, false, null, {}, {}, {}, {}, {}, {}, {})
        }
        compose.onNodeWithContentDescription("Group options").performClick()
        compose.onNodeWithText("Leave group").assertExists()
        compose.onNodeWithText("Edit group").assertDoesNotExist()
        me = "Sam"
        compose.onNodeWithText("Edit group").assertExists()
    }

    /** Needs a running backend: set INTERCOMM_TEST_SERVER to its address. */
    @Test fun `chats on a real server, through a lost connection`() {
        val server = System.getenv("INTERCOMM_TEST_SERVER")
        assumeTrue(server != null)
        val app = RuntimeEnvironment.getApplication()
        val (sam, asha) = runBlocking { Backend.signUp(server!!, "Sam") to Backend.signUp(server, "Asha") }
        val team = runBlocking {
            Backend.createTeam(server!!, sam, "Chat", "").also { Backend.joinTeam(server, asha, it.token) }
        }
        Settings(app).apply { this.server = server!!; this.team = team; login = sam; name = "Sam" }

        // Asha's phone: the same storage and connection code, with its own database.
        val ashaDb = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build().messages()
        val ashaPhone = CoroutineScope(Dispatchers.IO)
        ashaPhone.launch {
            CrewLink(server!!, asha).run(0, ashaDb.unsent(), ashaDb.readMarks()) { json ->
                if (json.getString("type") == "messages") {
                    val all = json.getJSONArray("messages")
                    ashaDb.save(List(all.length()) { Message.parse(all.getJSONObject(it)) })
                }
            }
        }
        val service = Robolectric.buildService(ShiftService::class.java).create().startCommand(0, 1)
        val callbacks = shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks.toList()
        callbacks.forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
        until("live") { ShiftService.state.value.live }

        val model = TeamModel(app)
        val page = Page.NewGroup()
        model.open(page)
        model.createGroup(page.id, " Sound ", setOf(asha.id))
        until("group") { ShiftService.state.value.groups.any { it.name == "Sound" } && !model.state.value.busy }
        assertEquals(Page.Home, model.state.value.page)
        val chat = ShiftService.state.value.groups.single().chat

        fun has(dao: MessageDao) = runBlocking { dao.inChat(chat).first() }
        val samDb = AppDatabase.get(app).messages()
        fun texts(dao: MessageDao) = has(dao).filter { it.seq != null }.map { it.text }
        model.send(chat, "one")
        until("one arrives") { texts(ashaDb) == listOf("one") && texts(samDb) == listOf("one") }

        callbacks.forEach { it.onLost(ShadowNetwork.newInstance(1)) }
        until("out of range") { ShiftService.state.value.outOfRange }
        model.send(chat, "two")
        until("two saved") { has(samDb).size == 2 }
        model.send(chat, "three")
        runBlocking { ashaDb.save(listOf(Message.new(chat, asha.id, "from Asha"))) }
        until("Asha's is delivered") { texts(ashaDb) == listOf("one", "from Asha") }
        until("three saved") { has(samDb).size == 3 }
        assertEquals("unsent ones come last", "three", runBlocking { model.last().first() }.getValue(chat).text)
        assertEquals(listOf("one"), texts(samDb))

        callbacks.forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
        val all = listOf("one", "from Asha", "two", "three")
        until("Asha has everything") { texts(ashaDb) == all }
        until("Sam has everything") { texts(samDb) == all }
        assertEquals(mapOf(chat to 1), runBlocking { model.unread().first() })
        assertEquals("three", runBlocking { model.last().first() }.getValue(chat).text)
        val shown = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
        assertTrue(shown.any { it.extras.getString("android.text") == "Asha: from Asha" })
        runBlocking { model.markRead(chat) }
        assertEquals(emptyMap<String, Int>(), runBlocking { model.unread().first() })

        ashaPhone.cancel()
        service.destroy()
    }

    @Test fun `the list shows the last message, its sender and new ones`() {
        compose.setContent { home(busyShift.copy(live = false), unread = mapOf("crew:Asha" to 2))() }
        compose.onNodeWithText("Asha: Mic 4 is crackling, can you check it?").assertExists()
        compose.onNodeWithText("Ravi: Dimmer 3 is back on").assertExists()
        compose.onNodeWithText("You: Doors open at six").assertExists()
        compose.onNodeWithText("Can you cover the desk for ten minutes?").assertExists()
        compose.onNodeWithContentDescription("2 new messages").assertExists()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("No messages yet")) // Behind the alert button at first.
        compose.onNodeWithText("Out of range").assertDoesNotExist()
    }

    @Test fun `goes on shift by default, but not after switching off`() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        var shown by mutableStateOf(true)
        compose.setContent { if (shown) Home(team, "Sam", emptyMap(), emptyMap(), {}, {}, {}, {}, emptyList(), {}, {}, {}) }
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
        fun ashaSees() = runBlocking { Backend.team(server!!, asha) }.crew.first { it.name == "Sam" }.status

        val service = Robolectric.buildService(ShiftService::class.java).create().startCommand(0, 1)
        val callbacks = shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks.toList()
        callbacks.forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
        until("live") { ShiftService.state.value.live }
        assertEquals(listOf(Status.Off, Status.On), ShiftService.state.value.crew.map { it.status })
        assertEquals(Status.On, ashaSees())

        // An alert, a receipt, the phone's details and a test call go through the same connection.
        val alert = "alert-from-the-real-test"
        assertTrue(ShiftService.send(JSONObject().put("type", "alert").put("id", alert).put("text", "Fire")))
        until("alert") { ShiftService.state.value.alerts.any { it.id == alert && it.sender == sam.id } }
        assertNull("not for its sender", ShiftService.state.value.alerting(sam.id))
        ShiftService.send(JSONObject().put("type", "alert-end").put("id", alert))
        until("alert ended") { ShiftService.state.value.alerts.isEmpty() }
        val chat = "crew:${asha.id}"
        runBlocking { AppDatabase.get(app).messages().save(listOf(Message.new(chat, sam.id, "Hello"))) }
        until("sent") { runBlocking { AppDatabase.get(app).messages().inChat(chat).first() }.single().seq != null }
        until("got its own message") { ShiftService.state.value.marks.got[sam.id] != null }
        runBlocking { AppDatabase.get(app).messages().markRead(chat) }
        until("read it") { ShiftService.state.value.marks.reads[chat]?.get(sam.id) != null }
        assertTrue(TestCalls.start(Settings(app), 0))
        until("test call") { TestCalls.ringing.value }
        TestCalls.worked(Settings(app))
        assertEquals(TestResult.Worked, Settings(app).testCall?.result(System.currentTimeMillis()))

        var noticed = false
        val watch = CoroutineScope(Dispatchers.Unconfined)
        watch.launch { ShiftService.state.collect { if (it.outOfRange || !it.live) noticed = true } }
        callbacks.forEach { it.onLost(ShadowNetwork.newInstance(1)) }
        until("server notices the gap") { ashaSees() == Status.Away }
        callbacks.forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
        until("back after a short gap") { ashaSees() == Status.On }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(12))
        watch.cancel()
        assertEquals("a short gap stays quiet", false, noticed)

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

    private val phones = mutableListOf<SetupModel>()

    /** Or a phone from an earlier test handles what happens to the team first. */
    @After fun stopPhones() = phones.forEach { it.viewModelScope.cancel() }

    private fun phone(wifi: Boolean = true): SetupModel {
        val app = RuntimeEnvironment.getApplication()
        val manager = shadowOf(app.getSystemService(ConnectivityManager::class.java))
        val model = SetupModel(app).also(phones::add)
        model.onVisible()
        if (wifi) manager.networkCallbacks.forEach { it.onAvailable(ShadowNetwork.newInstance(1)) }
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
