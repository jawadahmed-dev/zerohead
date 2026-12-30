package app.zerohead.desktop

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DrawnTest {
    @Test
    fun aCardThatIsOnlyAProgramIsSlow() {
        assertTrue(isSlow("SOFTWARE_FAST", ""))
        assertTrue(isSlow("SOFTWARE_COMPAT", ""))
        assertTrue(isSlow("DIRECT3D", "Video card: Microsoft Basic Render Driver"))
        assertTrue(isSlow("OPENGL", "Renderer: llvmpipe (LLVM 15.0.7, 256 bits)"))
        assertFalse(isSlow("DIRECT3D", "Video card: NVIDIA GeForce RTX 3060"))
        assertFalse(isSlow("METAL", "Video card: Apple M2"))
        assertFalse(isSlow("UNKNOWN", ""))
    }
}
