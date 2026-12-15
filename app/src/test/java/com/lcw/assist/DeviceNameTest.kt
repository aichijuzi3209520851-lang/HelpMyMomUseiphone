package com.lcw.assist

import com.lcw.assist.data.Config
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceNameTest {
    @Test fun trimsAndCollapsesWhitespace() {
        assertEquals("妈妈的手机", Config.cleanDeviceName("  妈妈的手机  "))
        assertEquals("妈妈 的手机", Config.cleanDeviceName(" 妈妈\t 的手机 "))
    }

    @Test fun rejectsBlankControlAndOverlongNames() {
        assertNull(Config.cleanDeviceName("   "))
        assertNull(Config.cleanDeviceName("a\u0007b"))
        assertNull(Config.cleanDeviceName("长".repeat(Config.MAX_DEVICE_NAME_LENGTH + 1)))
    }
}