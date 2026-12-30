package io.github.pr0zak.avinoxsync

import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var openRide by mutableStateOf<Int?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyncWorker.schedule(this)
        // Left from app versions that read Avinox Ride's files over wireless debugging.
        for (f in listOf("adb_key.pk8", "adb_cert.der")) java.io.File(filesDir, f).delete()
        // Debug builds: `am start -n <pkg>/.MainActivity --ez sync true`
        // runs a sync without touching the screen.
        debugSync(intent)
        // Only when it is opened: turning the phone creates it again with the same intent.
        if (savedInstanceState == null) openRide = intent?.getIntExtra(RideNotice.EXTRA_RIDE, -1)?.takeIf { it > 0 }

        setContent {
            AvinoxTheme {
                // Dark status/nav bar icons on the light theme, light on the dark one.
                val light = !Avx.c.dark
                androidx.compose.runtime.SideEffect {
                    androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = light
                        isAppearanceLightNavigationBars = light
                    }
                }
                Surface(Modifier.fillMaxSize(), color = Avx.c.app) {
                    AppNav(
                        openRide = openRide, onOpened = { openRide = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getIntExtra(RideNotice.EXTRA_RIDE, -1).takeIf { it > 0 }?.let { openRide = it }
        debugSync(intent)
    }

    private fun debugSync(intent: android.content.Intent?) {
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("sync", false) == true) {
            lifecycleScope.launch { Syncer.run(this@MainActivity) }
        }
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("blelive", false) == true) {
            lifecycleScope.launch {
                val l = BikeBle.live(this@MainActivity)
                AppLog.i("AvinoxBle", "live = ${l?.copy(lat = null, lon = null)} position=${l?.lat != null}")
            }
        }
        if (BuildConfig.DEBUG && intent?.hasExtra("demoCharging") == true) {
            DemoFlags.charging = intent.getBooleanExtra("demoCharging", false)
            // `--ei demoBattery N` starts the demo at N% and adds 1% every 0.3 s, up to the 80% limit.
            val start = intent.getIntExtra("demoBattery", -1)
            if (DemoFlags.charging && start in 0..100) {
                DemoFlags.battery = start
                lifecycleScope.launch {
                    while (DemoFlags.charging && DemoFlags.battery < 80) {
                        kotlinx.coroutines.delay(300); DemoFlags.battery++
                    }
                    // At the limit a real bike stops charging and stays plugged in.
                    if (DemoFlags.battery >= 80) { DemoFlags.plugged = true; DemoFlags.charging = false }
                }
            }
        }
        // `--ez demoDischarging true --ei demoBattery N`: the bike on and riding, the battery
        // dropping 1% every 0.3 s from N% to 12%, through the amber and red levels.
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("demoDischarging", false) == true) {
            DemoFlags.discharging = true
            DemoFlags.battery = intent.getIntExtra("demoBattery", 60).coerceIn(13, 100)
            lifecycleScope.launch {
                while (DemoFlags.discharging && DemoFlags.battery > 12) {
                    kotlinx.coroutines.delay(300); DemoFlags.battery--
                }
            }
        }
        if (BuildConfig.DEBUG && intent?.hasExtra("demoPlugged") == true) {
            DemoFlags.plugged = intent.getBooleanExtra("demoPlugged", false)
        }
        // `--ez demoLive true`: the live ride view with made-up values.
        if (BuildConfig.DEBUG && intent?.hasExtra("demoLive") == true) {
            LiveRide.demo = intent.getBooleanExtra("demoLive", false)
        }
    }
}

private enum class Tab(val label: String, val on: ImageVector, val off: ImageVector) {
    HOME("Home", Icons.Filled.Home, Icons.Outlined.Home),
    RIDES("Rides", Icons.Filled.Timeline, Icons.Filled.Timeline),
    BIKE("Bike", Icons.AutoMirrored.Filled.DirectionsBike, Icons.AutoMirrored.Outlined.DirectionsBike),
    SETTINGS("Settings", Icons.Filled.Settings, Icons.Outlined.Settings),
}

/**
 * Four tabs (Home, Rides, Bike, Settings) and, over them, a stack of detail
 * screens (a ride, the suspension setup) that hide the tab bar.
 */
@Composable
private fun AppNav(openRide: Int? = null, onOpened: () -> Unit = {}) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    // Saved, so turning the phone keeps the screen that is open.
    var stack by rememberSaveable { mutableStateOf(listOf<String>()) }
    // Opened from the "ride synced" notification: go straight to that ride.
    LaunchedEffect(openRide) {
        if (openRide != null) { stack = listOf("ride:$openRide"); onOpened() }
    }
    val push = { s: String -> stack = stack + s }
    val pop = { if (stack.isNotEmpty()) stack = stack.dropLast(1) }
    BackHandler(enabled = stack.isNotEmpty() || tab != Tab.HOME) {
        if (stack.isNotEmpty()) pop() else tab = Tab.HOME
    }
    val snack = remember { SnackbarHostState() }
    val m = rememberBikeModel(active = stack.isEmpty() && (tab == Tab.HOME || tab == Tab.BIKE), snack = snack)
    // Rides are read from the phone: cheap, so read again on every tab change
    // (a ride copied in Settings shows up on Home and Rides at once).
    LaunchedEffect(tab, stack.size) { m.reload() }
    BikeDialogs(m)
    val c = Avx.c

    // A detail screen replaces the tabs; this keeps their scroll positions and choices until it closes.
    val tabs = rememberSaveableStateHolder()
    val top = stack.lastOrNull()
    if (top != null) {
        Box(Modifier.fillMaxSize()) {
            when {
                top == "suspension" -> SuspensionScreen(onBack = pop)
                top == "live" -> LiveRideScreen(onBack = pop)
                top == "bikedata" -> BikeDataScreen(onBack = pop)
                top.startsWith("ride:") -> Box(Modifier.fillMaxSize().background(c.app).systemBarsPadding()) {
                    // A notification can open another ride from here: nothing of this one stays.
                    androidx.compose.runtime.key(top) { RideScreen(top.removePrefix("ride:").toInt(), onBack = pop) }
                }
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).systemBarsPadding())
        }
        return
    }
    tabs.SaveableStateProvider("tabs") {
        Scaffold(
            containerColor = c.app,
            contentWindowInsets = WindowInsets(0),
            snackbarHost = { SnackbarHost(snack) },
            bottomBar = {
                Column {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
                    NavigationBar(containerColor = c.app, tonalElevation = 0.dp) {
                        Tab.entries.forEach { t ->
                            NavigationBarItem(
                                selected = tab == t,
                                onClick = { tab = t },
                                // Material's pill highlight is replaced by the app's rounded square.
                                icon = {
                                    Box(
                                        Modifier.clip(AvxButtonShape).background(if (tab == t) c.accentSoft else Color.Transparent)
                                            .padding(horizontal = 20.dp, vertical = 4.dp),
                                    ) { Icon(if (tab == t) t.on else t.off, null) }
                                },
                                label = { Text(t.label, fontSize = 11.sp, fontWeight = if (tab == t) FontWeight.SemiBold else FontWeight.Medium) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = c.accent, selectedTextColor = c.accent, indicatorColor = Color.Transparent,
                                    unselectedIconColor = c.mute, unselectedTextColor = c.mute,
                                ),
                            )
                        }
                    }
                }
            },
        ) { pad ->
            // Swipe left and right between the tabs; the bottom bar and the pager stay in step.
            val pager = rememberPagerState(initialPage = tab.ordinal) { Tab.entries.size }
            LaunchedEffect(tab) { if (pager.currentPage != tab.ordinal) pager.animateScrollToPage(tab.ordinal) }
            LaunchedEffect(pager) {
                // Not the first value: a page kept from before must not undo a tab chosen since.
                snapshotFlow { pager.settledPage }.drop(1).collect { tab = Tab.entries[it] }
            }
            HorizontalPager(pager, Modifier.padding(pad).fillMaxSize(), beyondViewportPageCount = 1, key = { Tab.entries[it].name }) { page ->
                when (Tab.entries[page]) {
                    Tab.HOME -> Box(Modifier.fillMaxSize().statusBarsPadding()) {
                        HomeScreen(
                            m,
                            onRides = { tab = Tab.RIDES },
                            onRide = { push("ride:$it") },
                            onSuspension = { push("suspension") },
                            onSettings = { tab = Tab.SETTINGS },
                        )
                    }
                    Tab.RIDES -> Box(Modifier.fillMaxSize().statusBarsPadding()) { RidesScreen(m, onRide = { push("ride:$it") }) }
                    Tab.BIKE -> Box(Modifier.fillMaxSize().statusBarsPadding()) { BikeScreen(m, onLive = { push("live") }, onSuspension = { push("suspension") }, onBikeData = { push("bikedata") }) }
                    Tab.SETTINGS -> Box(Modifier.fillMaxSize()) { SettingsScreen(shown = pager.settledPage == Tab.SETTINGS.ordinal) }
                }
            }
        }
    }
}
