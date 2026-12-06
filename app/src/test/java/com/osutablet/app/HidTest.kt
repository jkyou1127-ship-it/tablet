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

    @Test fun penDescriptorIsBalanced() = checkBalanced(hidDescriptor(pen = true))
    @Test fun mouseDescriptorIsBalanced() = checkBalanced(hidDescriptor(pen = false))

    @Test fun penHoverIsInRangeWithoutTip() {
        val r = penReport(100, 200, inRange = true, buttons = 0)
        assertEquals(6, r.size)
        assertEquals(0x10, r[0].toInt())
        assertEquals(100, (r[1].toInt() and 0xFF) or ((r[2].toInt() and 0xFF) shl 8))
        assertEquals(200, (r[3].toInt() and 0xFF) or ((r[4].toInt() and 0xFF) shl 8))
        assertEquals(0, r[5].toInt())
    }

    @Test fun penLiftedIsOutOfRange() = assertEquals(0, penReport(0, 0, inRange = false, buttons = 0)[0].toInt())

    @Test fun mouseLeftBecomesPenTip() {
        val r = penReport(0, 0, inRange = true, buttons = 1)
        assertEquals(0x11, r[0].toInt()); assertEquals(0xFF, r[5].toInt() and 0xFF)
    }

    private fun checkBalanced(bytes: ByteArray) {
        // 0xA1(Collection) 과 0xC0(End Collection), Push/Pop 개수가 맞아야 PC 가 장치를 받아들인다.
        var i = 0; var open = 0; var push = 0
        val d = bytes.map { it.toInt() and 0xFF }
        while (i < d.size) {
            val prefix = d[i]
            if (prefix == 0xA1) open++
            if (prefix == 0xC0) open--
            if (prefix == 0xA4) push++
            if (prefix == 0xB4) push--
            val size = when (prefix and 0x03) { 3 -> 4; else -> prefix and 0x03 }
            i += 1 + size
        }
        assertEquals(0, open)
        assertEquals(0, push)
        assertEquals(d.size, i)
    }

    @Test fun keyChoicesAreUnique() {
        assertEquals(Keys.choices.size, Keys.choices.map { it.second }.toSet().size)
        assertEquals("Z", Keys.name(Keys.Z)); assertEquals("X", Keys.name(Keys.X))
    }
}
