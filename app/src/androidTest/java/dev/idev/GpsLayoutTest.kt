package dev.idev

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.*

class GpsLayoutTest {
    @Test
    fun responsive() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val preview = InstrumentationRegistry.getArguments().getString("preview") == "yes"
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for (wide in listOf(false, true)) {
                val ready = CountDownLatch(1)
                val draft =
                    RouteDraft().apply {
                        selected.value = true
                        routing.value = true
                        streets.value = false
                        pin.value = Geo(52.517037, 13.38886)
                        path.value =
                            listOf(
                                Geo(52.512, 13.38),
                                Geo(52.518, 13.385),
                                pin.value,
                                Geo(52.521, 13.4),
                            )
                    }
                scenario.onActivity { a ->
                    a.setContent {
                        MaterialTheme(
                            colorScheme =
                                darkColorScheme(
                                    primary = Mint,
                                    onPrimary = Ink,
                                    surface = Panel,
                                    onSurface = androidx.compose.ui.graphics.Color.White,
                                )
                        ) {
                            val density = androidx.compose.ui.platform.LocalDensity.current
                            val testDensity =
                                androidx.compose.ui.unit.Density(
                                    if (wide) 1.3f else density.density
                                )
                            androidx.compose.runtime.CompositionLocalProvider(
                                androidx.compose.ui.platform.LocalDensity provides testDensity
                            ) {
                                Column(Modifier.fillMaxSize().background(Ink)) {
                                    Column(
                                        Modifier.fillMaxWidth()
                                            .height(if (wide) 310.dp else 654.dp)
                                            .padding(horizontal = 16.dp)
                                    ) {
                                        LocationPanel(
                                            a.tools,
                                            State(uid = "fixture", transport = "Wi-Fi"),
                                            draft,
                                            Modifier.onGloballyPositioned {
                                                if (
                                                    it.size.height >
                                                        with(testDensity) { 140.dp.toPx() } &&
                                                        it.size.width >
                                                            with(testDensity) { 260.dp.toPx() }
                                                )
                                                    ready.countDown()
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Assert.assertTrue("Usable map, landscape=$wide", ready.await(6, TimeUnit.SECONDS))
                inst.waitForIdleSync()
                if (preview) {
                    android.os.SystemClock.sleep(3000)
                    scenario.onActivity { a ->
                        val v = a.findViewById<android.view.View>(android.R.id.content)
                        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                        v.draw(Canvas(bmp))
                        a.openFileOutput("gps-${wide}.png", 0).use {
                            bmp.compress(Bitmap.CompressFormat.PNG, 90, it)
                        }
                        val icon = a.applicationInfo.loadIcon(a.packageManager)
                        val image = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
                        icon.setBounds(0, 0, 256, 256)
                        icon.draw(Canvas(image))
                        a.openFileOutput("gps-icon.png", 0).use {
                            image.compress(Bitmap.CompressFormat.PNG, 90, it)
                        }
                    }
                }
            }
        }
    }
}
