package com.osutablet.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class HidTest {
    @Test fun zAndXGoInKeySlots() {
        val r = keyboardReport(listOf(Keys.Z, Keys.X))
        assertArrayEquals(byteArrayOf(0, 0, 0x1D, 0x1B, 0, 0, 0, 0), r)
    }

    @Test fun shiftIsAModifierBit() {
        val r = keyboardReport(listOf(0xE1, Keys.Z))
        assertEquals(0x02, r[0].toInt())
        assertEquals(0x1D, r[2].toInt())
    }

    @Test fun mouseButtonsAreNotKeyboardKeys() {
        assertArrayEquals(ByteArray(8), keyboardReport(listOf(Keys.MOUSE_LEFT, Keys.MOUSE_RIGHT)))
    }

    @Test fun duplicateKeysAppearOnce() {
        val r = keyboardReport(listOf(Keys.Z, Keys.Z))
        assertEquals(0x1D, r[2].toInt()); assertEquals(0, r[3].toInt())
    }

    @Test fun descriptorCollectionsAreBalanced() {
        // 0xA1(Collection) 과 0xC0(End Collection) 개수가 같아야 PC 가 장치를 받아들인다.
        var i = 0; var open = 0
        val d = HID_DESCRIPTOR.map { it.toInt() and 0xFF }
        while (i < d.size) {
            val prefix = d[i]
            if (prefix == 0xA1) open++
            if (prefix == 0xC0) open--
            val size = when (prefix and 0x03) { 3 -> 4; else -> prefix and 0x03 }
            i += 1 + size
        }
        assertEquals(0, open)
        assertEquals(d.size, i)
    }

    @Test fun keyChoicesAreUnique() {
        assertEquals(Keys.choices.size, Keys.choices.map { it.second }.toSet().size)
        assertEquals("Z", Keys.name(Keys.Z)); assertEquals("X", Keys.name(Keys.X))
    }
}
