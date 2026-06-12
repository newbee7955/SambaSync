package com.sambasync.tool

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ApplicationBootTest {

    @Test
    fun testApplicationContextIsNotNull() {
        // Context of the app under test.
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        assertNotNull("Application context should not be null", appContext)
        assertEquals("com.sambasync.tool", appContext.packageName)
        
        // Ensure that the application class is properly initialized
        val application = appContext.applicationContext as? SambaSyncApplication
        assertNotNull("Application class should be SambaSyncApplication", application)
    }
}
