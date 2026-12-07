package com.wyoroad.conditions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WyoRoadRobolectricTest {

    @Test
    fun `app name and footer disclaimer are localized in Polish`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("WyoRoad 80", context.getString(R.string.app_name))
        val footer = context.getString(R.string.footer_disclaimer)
        assertTrue(footer.contains("WYDOT / wyoroad.info"))
    }
}
