package io.github.sunsind.sunlith

import android.Manifest
import android.os.Bundle
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.UUID
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetSmokeTest {
    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(*buildList {
        add(Manifest.permission.READ_CALENDAR)
        add(Manifest.permission.WRITE_CALENDAR)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray())

    @Test
    fun widgetDisplaysRealProviderEventsAndOpensTheEditor() {
        requireEmulator()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        val preferences = SharedPreferencesSnapshot(context)
        try {
            showWidget(instrumentation, context, device)
        } finally {
            preferences.restore()
        }
    }

    private fun showWidget(instrumentation: android.app.Instrumentation, context: android.content.Context, device: UiDevice) {
        val account = "Sunlith widget smoke test ${UUID.randomUUID()}"
        val calendarId = DemoFixtureTest().seedAndLaunch(account)
        val widgetHost = TestWidgetHost(instrumentation, context, device, 20261104)
        try {
            widgetHost.start()
            val driving = By.res(context.packageName, "widget_title").text("Driving class")
            assertTrue("The widget must load Driving class through its real collection service.", device.wait(Until.hasObject(driving), 15_000))
            assertTrue("The widget must load the next day's real provider event.", device.wait(Until.hasObject(By.res(context.packageName, "widget_title").text("Dentist appointment")), 10_000))
            val file = File(context.getExternalFilesDir(null), "sunlith-widget.png")
            assertTrue(device.takeScreenshot(file))
            instrumentation.sendStatus(0, Bundle().apply {
                putString("widgetScreenshot", file.absolutePath)
                putString("widgetHost", "Android AppWidgetHost in instrumentation; actual RemoteViews and provider data.")
            })
            requireNotNull(device.findObject(driving)).click()
            device.waitForIdle()
            widgetHost.hideOverlay()
            val edit = By.pkg(context.packageName).desc(context.getString(R.string.action_edit))
            val openedDetails = device.wait(Until.hasObject(edit), 10_000)
            if (!openedDetails) {
                device.takeScreenshot(File(context.getExternalFilesDir(null), "widget-failure.png"))
                device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "widget-failure.xml"))
            }
            assertTrue("Tapping a widget event must open that event's editable details.", openedDetails)
            device.waitForIdle()
            instrumentation.uiAutomation.serviceInfo = instrumentation.uiAutomation.serviceInfo
            requireNotNull(device.wait(Until.findObject(edit), 10_000)).click()
            val openedEditor = device.wait(Until.hasObject(By.pkg(context.packageName).clazz("android.widget.EditText").text("Driving class")), 10_000)
            if (!openedEditor) {
                device.takeScreenshot(File(context.getExternalFilesDir(null), "widget-failure.png"))
                device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "widget-failure.xml"))
            }
            assertTrue("The widget event must open the correct saved event in the editor.", openedEditor)
            requireNotNull(device.findObject(By.pkg(context.packageName).desc(context.getString(R.string.action_close)))).click()
            requireNotNull(device.wait(Until.findObject(By.pkg(context.packageName).desc(context.getString(R.string.action_back))), 10_000)).click()
            device.waitForIdle()
            widgetHost.showOverlay()
            val add = requireNotNull(device.wait(Until.findObject(By.res(context.packageName, "widget_add").desc(context.getString(R.string.action_new_event))), 10_000)) { "The widget must expose an accessible add button." }
            add.click()
            device.waitForIdle()
            widgetHost.hideOverlay()
            assertTrue("The widget add action must open the event editor.", device.wait(Until.hasObject(By.pkg(context.packageName).text(context.getString(R.string.editor_new))), 10_000))
        } finally {
            widgetHost.close()
            context.contentResolver.delete(localCalendarUri(calendarId, account), null, null)
        }
    }
}
